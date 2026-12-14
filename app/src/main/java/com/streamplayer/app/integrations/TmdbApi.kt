package com.streamplayer.app.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Fundos cinematográficos do login/perfis (TMDB trending), como no app atual.
 * A chave vem do BuildConfig (segredo TMDB_API_KEY do CI / variável de ambiente local) — nunca no código, logs ou relatos.
 */
object TmdbConfig {
    val API_KEY: String = com.streamplayer.app.BuildConfig.TMDB_API_KEY
    const val IMAGE_BASE = "https://image.tmdb.org/t/p/original"
}

@Serializable
private data class TrendingResponse(
    val results: List<TrendingItem> = emptyList(),
) {
    @Serializable
    data class TrendingItem(
        @SerialName("backdrop_path") val backdropPath: String? = null,
        val title: String? = null,
        val name: String? = null,
    )
}

class TmdbRepository(
    private val client: OkHttpClient = FirebaseActivation.defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var cache: List<String> = emptyList()

    /** URLs dos fundos em alta (filmes + séries). Cache em memória; vazio = usar o fundo reserva. */
    suspend fun backdropUrls(): List<String> {
        if (cache.isNotEmpty()) return cache
        val urls = mutableListOf<String>()
        for (type in listOf("movie", "tv")) {
            val req =
                Request
                    .Builder()
                    .url("https://api.themoviedb.org/3/trending/$type/week?api_key=${TmdbConfig.API_KEY}")
                    .get()
                    .build()
            val body =
                withContext(Dispatchers.IO) {
                    runCatching { client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } }.getOrNull()
                } ?: continue
            val parsed = runCatching { json.decodeFromString<TrendingResponse>(body) }.getOrNull() ?: continue
            parsed.results.mapNotNull { it.backdropPath }.forEach { urls.add(TmdbConfig.IMAGE_BASE + it) }
        }
        cache = urls.shuffled()
        return cache
    }

    // ---------- Fotos do elenco (igual ao v41: search/person, w185) ----------

    private val personPhotoCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val personPhotoInFlight =
        java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<String?>>()
    private val personPhotoOwners = mutableSetOf<String>()

    /**
     * Foto do ator pelo nome (1 busca por ator; cache + deduplicação, como no
     * v41). Primeiro resultado COM foto (o primeiro pode ser homônimo sem
     * profile_path). Sem foto/erro = null e a bola fica com a inicial.
     */
    suspend fun personPhotoUrl(name: String): String? {
        val key = name.trim()
        val cached = personPhotoCache[key]
        return when {
            key.isEmpty() -> null
            cached != null -> cached.ifEmpty { null }
            else -> fetchPersonPhoto(key)
        }
    }

    private suspend fun fetchPersonPhoto(key: String): String? {
        val deferred =
            personPhotoInFlight.computeIfAbsent(key) {
                kotlinx.coroutines.CompletableDeferred()
            }
        // Só o primeiro a chegar busca; os demais aguardam o mesmo resultado.
        val isOwner = synchronized(personPhotoOwners) { personPhotoOwners.add(key) }
        if (!isOwner) return deferred.await()
        val url = searchPersonPhoto(key)
        personPhotoCache[key] = url ?: ""
        deferred.complete(url)
        personPhotoInFlight.remove(key)
        synchronized(personPhotoOwners) { personPhotoOwners.remove(key) }
        return url
    }

    private suspend fun searchPersonPhoto(key: String): String? =
        runCatching {
            val encoded = java.net.URLEncoder.encode(key, "UTF-8")
            val req =
                Request
                    .Builder()
                    .url(
                        "https://api.themoviedb.org/3/search/person?api_key=${TmdbConfig.API_KEY}" +
                            "&query=$encoded&language=pt-BR",
                    ).get()
                    .build()
            val body =
                withContext(Dispatchers.IO) {
                    runCatching {
                        client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
                    }.getOrNull()
                } ?: return@runCatching null
            val parsed = runCatching { json.decodeFromString<PersonSearchResponse>(body) }.getOrNull()
            parsed
                ?.results
                ?.firstOrNull { !it.profilePath.isNullOrEmpty() }
                ?.profilePath
                ?.let { "https://image.tmdb.org/t/p/w185$it" }
        }.getOrNull()

    // ---------- Trailer e nota do título (v2.3, pra frente de UI) ----------

    /** Ficha TMDB resumida de um título da lista. */
    data class TmdbTitleInfo(
        val tmdbId: Long,
        // "movie" | "tv"
        val kind: String,
        val title: String,
        // Nota média TMDB (0–10); null = sem nota.
        val rating: Double?,
        val voteCount: Int = 0,
        // URL do trailer no YouTube (assistir), ou null se não houver.
        val trailerUrl: String? = null,
        val overview: String? = null,
        val posterUrl: String? = null,
        val backdropUrl: String? = null,
        val year: Int? = null,
    )

    private val titleInfoCache = java.util.concurrent.ConcurrentHashMap<String, TmdbTitleInfo>()

    /**
     * Ficha do título pelo nome (e ano, quando a lista informa):
     * nota + trailer + sinopse/capas do TMDB. [kind] = "movie" ou
     * "series"/"tv". Título limpo antes da busca; resultado em cache.
     * Null = não achou/sem rede (a tela segue com os dados da lista).
     */
    suspend fun titleInfo(
        title: String,
        year: Int? = null,
        kind: String = "movie",
    ): TmdbTitleInfo? {
        val clean =
            com.streamplayer.core.TitleCleaner
                .clean(title)
        if (clean.isEmpty()) return null
        val type = if (kind == "series" || kind == "tv") "tv" else "movie"
        val cacheKey = "$type|${clean.lowercase()}|${year ?: 0}"
        titleInfoCache[cacheKey]?.let { return it }
        val found = searchTitle(clean, year, type) ?: return null
        val trailer = trailerFor(found.tmdbId, type)
        val info = found.copy(trailerUrl = trailer)
        titleInfoCache[cacheKey] = info
        return info
    }

    /** Só o trailer (YouTube) do título; null se não houver. */
    suspend fun trailerUrl(
        title: String,
        year: Int? = null,
        kind: String = "movie",
    ): String? = titleInfo(title, year, kind)?.trailerUrl

    /** Só a nota TMDB (0–10) do título; null se não houver. */
    suspend fun rating(
        title: String,
        year: Int? = null,
        kind: String = "movie",
    ): Double? = titleInfo(title, year, kind)?.rating

    private suspend fun searchTitle(
        title: String,
        year: Int?,
        type: String,
    ): TmdbTitleInfo? =
        runCatching {
            val encoded = java.net.URLEncoder.encode(title, "UTF-8")
            val yearParam =
                when {
                    year == null || year <= 0 -> ""
                    type == "tv" -> "&first_air_date_year=$year"
                    else -> "&year=$year"
                }
            val body =
                tmdbGet("search/$type?query=$encoded&language=pt-BR&include_adult=false$yearParam")
                    ?: return@runCatching null
            val parsed = json.decodeFromString<TitleSearchResponse>(body)
            // Melhor candidato: título igual (sem acento/caixa) primeiro,
            // depois o mais votado — homônimo obscuro não rouba o lugar.
            val best =
                parsed.results
                    .filter { it.id > 0 }
                    .sortedWith(
                        compareByDescending<TitleSearchResponse.TitleItem> {
                            normalizeTitle(it.title ?: it.name ?: "") == normalizeTitle(title)
                        }.thenByDescending { it.voteCount },
                    ).firstOrNull() ?: return@runCatching null
            TmdbTitleInfo(
                tmdbId = best.id,
                kind = type,
                title = best.title ?: best.name ?: title,
                rating = best.voteAverage?.takeIf { it > 0 },
                voteCount = best.voteCount,
                overview = best.overview?.takeIf { it.isNotBlank() },
                posterUrl = best.posterPath?.let { "https://image.tmdb.org/t/p/w500$it" },
                backdropUrl = best.backdropPath?.let { TmdbConfig.IMAGE_BASE + it },
                year = (best.releaseDate ?: best.firstAirDate)?.take(4)?.toIntOrNull(),
            )
        }.getOrNull()

    /** Trailer oficial do YouTube (pt-BR primeiro, depois qualquer idioma). */
    private suspend fun trailerFor(
        tmdbId: Long,
        type: String,
    ): String? {
        for (language in listOf("pt-BR", "en-US")) {
            val body = tmdbGet("$type/$tmdbId/videos?language=$language") ?: continue
            val parsed = runCatching { json.decodeFromString<VideosResponse>(body) }.getOrNull() ?: continue
            val videos = parsed.results.filter { it.site.equals("YouTube", true) && !it.key.isNullOrEmpty() }
            val best =
                videos.firstOrNull { it.type.equals("Trailer", true) && it.official }
                    ?: videos.firstOrNull { it.type.equals("Trailer", true) }
                    ?: videos.firstOrNull { it.type.equals("Teaser", true) }
                    ?: videos.firstOrNull()
            if (best != null) return "https://www.youtube.com/watch?v=${best.key}"
        }
        return null
    }

    private suspend fun tmdbGet(pathAndQuery: String): String? {
        val separator = if (pathAndQuery.contains('?')) "&" else "?"
        val req =
            Request
                .Builder()
                .url("https://api.themoviedb.org/3/$pathAndQuery${separator}api_key=" + TmdbConfig.API_KEY)
                .get()
                .build()
        return withContext(Dispatchers.IO) {
            runCatching {
                client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
            }.getOrNull()
        }
    }

    private fun normalizeTitle(raw: String): String =
        java.text.Normalizer
            .normalize(raw.lowercase().trim(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
}

@Serializable
private data class PersonSearchResponse(
    val results: List<PersonItem> = emptyList(),
) {
    @Serializable
    data class PersonItem(
        @SerialName("profile_path") val profilePath: String? = null,
        val name: String? = null,
    )
}

@Serializable
private data class TitleSearchResponse(
    val results: List<TitleItem> = emptyList(),
) {
    @Serializable
    data class TitleItem(
        val id: Long = 0,
        val title: String? = null,
        val name: String? = null,
        @SerialName("vote_average") val voteAverage: Double? = null,
        @SerialName("vote_count") val voteCount: Int = 0,
        val overview: String? = null,
        @SerialName("poster_path") val posterPath: String? = null,
        @SerialName("backdrop_path") val backdropPath: String? = null,
        @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null,
    )
}

@Serializable
private data class VideosResponse(
    val results: List<VideoItem> = emptyList(),
) {
    @Serializable
    data class VideoItem(
        val key: String? = null,
        val site: String? = null,
        val type: String? = null,
        val official: Boolean = false,
    )
}
