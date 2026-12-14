package com.streamplayer.app.integrations

import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Portal Stalker (MAG/Ministra) completo (v2.3): handshake com o MAC ->
 * token -> perfil -> gêneros/canais ao vivo, VOD/filmes, séries/episódios
 * (quando o portal oferece), EPG curto e URL de reprodução utilizável
 * (cmd direto ou create_link quando o portal exige).
 *
 * O portal varia muito entre fornecedores; este cliente cobre o caminho
 * padrão (stalker_portal/server/load.php) com leitura tolerante do JSON
 * (id pode vir número ou texto, lista pode vir em js.data ou js direto).
 * Portal que só tem ao vivo NÃO quebra: VOD/séries voltam vazios.
 *
 * Zap rápido: canal com cmd direto resolve SEM rede; create_link só é
 * chamado quando o cmd não traz URL utilizável.
 */
class StalkerClient(
    private val client: OkHttpClient = defaultClient(),
) {
    data class StalkerSession(
        val portalBase: String,
        val mac: String,
        val token: String,
    )

    /** Perfil do MAC no portal (validação + vencimento quando o portal informa). */
    data class StalkerProfile(
        val name: String = "",
        val status: String = "",
        val expDateEpochSeconds: Long? = null,
        val raw: String? = null,
    )

    data class StalkerCategory(
        val id: String,
        val name: String,
    )

    /** Item do portal (canal, filme ou série). [cmd] é o comando de reprodução cru. */
    data class StalkerItem(
        val id: String,
        val name: String,
        val categoryId: String = "",
        val logo: String? = null,
        val cmd: String = "",
        val plot: String? = null,
        val rating: String? = null,
        val year: String? = null,
        val isSeries: Boolean = false,
        val epgChannelId: String? = null,
    )

    data class StalkerEpisode(
        val id: String,
        val name: String,
        val season: Int = 0,
        val episodeNum: Int = 0,
        val cmd: String = "",
        val plot: String? = null,
        val image: String? = null,
    )

    data class StalkerEpgItem(
        val title: String,
        val description: String = "",
        val startTimestamp: Long = 0,
        val stopTimestamp: Long = 0,
    )

    private val json = Json { ignoreUnknownKeys = true }

    // Token vivo por portal+MAC: handshake uma vez, re-handshake se expirar.
    private val tokens = java.util.concurrent.ConcurrentHashMap<String, String>()

    // Dedupe de listas do portal (filmes e séries pedem a mesma lista VOD;
    // categorias de série caem nas de VOD): cache curto + trava, pra não
    // baixar o catálogo inteiro duas vezes nem martelar o portal.
    private val listMutex = Mutex()
    private val orderedCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<JsonObject>>>()

    private fun base(portalUrl: String): String {
        var b = portalUrl.trim().trimEnd('/')
        if (!b.startsWith("http://", ignoreCase = true) && !b.startsWith("https://", ignoreCase = true)) {
            b = "https://$b"
        }
        return b
    }

    private fun loadPhp(portalUrl: String): String {
        val b = base(portalUrl)
        return when {
            b.contains("load.php") -> b
            b.endsWith("/c") -> b.dropLast(2) + "/stalker_portal/server/load.php"
            else -> "$b/stalker_portal/server/load.php"
        }
    }

    private fun headers(
        mac: String,
        token: String? = null,
    ): Request.Builder {
        val b =
            Request
                .Builder()
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3",
                ).header("X-User-Agent", "Model: MAG250; Link: WiFi")
                .header("Cookie", "mac=${URLEncoder.encode(mac, "UTF-8")}; stb_lang=pt; timezone=America%2FSao_Paulo")
        if (!token.isNullOrEmpty()) b.header("Authorization", "Bearer $token")
        return b
    }

    private suspend fun get(
        url: String,
        mac: String,
        token: String? = null,
    ): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                client.newCall(headers(mac, token).url(url).get().build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull()
        }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    // ---------- Handshake / perfil (compatível com a tela antiga) ----------

    /** Passo 1: handshake — devolve o token bruto da resposta (JSON do portal). */
    suspend fun handshake(
        portalUrl: String,
        mac: String,
    ): String? {
        val url = "${loadPhp(portalUrl)}?type=stb&action=handshake&token=&prehash=&JsHttpRequest=1-xml"
        val body = get(url, mac)
        extractToken(body)?.let { tokens[tokenKey(portalUrl, mac)] = it }
        return body
    }

    /** Extrai o token do JSON do handshake ({"js":{"token":"..."}}). */
    fun extractToken(handshakeJson: String?): String? {
        if (handshakeJson == null) return null
        val m = Regex(""""token"\s*:\s*"([^"]+)"""").find(handshakeJson)
        return m?.groupValues?.get(1)
    }

    /** Passo 2: perfil do aparelho (valida o MAC no portal). Resposta crua. */
    suspend fun profile(
        portalUrl: String,
        mac: String,
        token: String,
    ): String? {
        val url =
            "${loadPhp(portalUrl)}?type=stb&action=get_profile&hd=1&num_banks=2" +
                "&stb_type=MAG250&image_version=218&video_out=hdmi&auth_second_step=1" +
                "&hw_version=1.7-BD-00&not_valid_token=0&JsHttpRequest=1-xml"
        return get(url, mac, token)
    }

    /** Lista de canais de TV do portal (itv). Resposta crua (compatibilidade). */
    suspend fun allChannels(
        portalUrl: String,
        mac: String,
        token: String,
    ): String? {
        val url = "${loadPhp(portalUrl)}?type=itv&action=get_all_channels&JsHttpRequest=1-xml"
        return get(url, mac, token)
    }

    /** Monta a sessão completa (handshake + token). Null se o portal recusar. */
    suspend fun openSession(
        portalUrl: String,
        mac: String,
    ): StalkerSession? {
        val token = extractToken(handshake(portalUrl, mac)) ?: return null
        return StalkerSession(base(portalUrl), mac.trim().uppercase(), token)
    }

    private fun tokenKey(
        portalUrl: String,
        mac: String,
    ): String = "${base(portalUrl)}|${mac.trim().uppercase()}"

    /** Token válido: reaproveita o vivo; sem token ou expirado, handshake de novo. */
    private suspend fun tokenFor(
        portalUrl: String,
        mac: String,
        forceNew: Boolean = false,
    ): String? {
        val key = tokenKey(portalUrl, mac)
        if (!forceNew) tokens[key]?.let { return it }
        return extractToken(handshake(portalUrl, mac))
    }

    /**
     * Chamada autenticada ao portal com UMA renovação de token se a
     * resposta vier vazia/negada (token expirado é o caso comum).
     */
    private suspend fun call(
        portalUrl: String,
        mac: String,
        query: String,
    ): String? {
        val cleanMac = mac.trim().uppercase()
        var token = tokenFor(portalUrl, cleanMac) ?: return null
        var body = get("${loadPhp(portalUrl)}?$query&JsHttpRequest=1-xml", cleanMac, token)
        if (body.isNullOrBlank() || body.contains("\"error\"", ignoreCase = true) && body.contains("token", ignoreCase = true)) {
            token = tokenFor(portalUrl, cleanMac, forceNew = true) ?: return body
            body = get("${loadPhp(portalUrl)}?$query&JsHttpRequest=1-xml", cleanMac, token)
        }
        return body
    }

    /** Perfil interpretado: nome/status/vencimento quando o portal informa. */
    suspend fun profileInfo(
        portalUrl: String,
        mac: String,
    ): StalkerProfile? {
        val token = tokenFor(portalUrl, mac) ?: return null
        val raw = profile(portalUrl, mac, token) ?: return null
        val js = jsObject(raw) ?: return StalkerProfile(raw = raw)
        // Portal que recusa o MAC responde erro no perfil: não é conexão.
        val error = js.str("error") ?: js.str("msg")
        if (!error.isNullOrEmpty() && js.str("name").isNullOrEmpty() && js.str("login").isNullOrEmpty()) {
            return null
        }
        val expRaw =
            js.str("expire_billing_date") ?: js.str("exp_date") ?: js.str("end_date") ?: js.str("tariff_expired_date")
        return StalkerProfile(
            name = TitleCleaner.clean(js.str("name") ?: js.str("login") ?: ""),
            status = js.str("status") ?: "",
            expDateEpochSeconds =
                com.streamplayer.core.XtreamUrls
                    .parseExpDateEpochSeconds(expRaw),
            raw = raw,
        )
    }

    // ---------- Ao vivo ----------

    suspend fun liveCategories(
        portalUrl: String,
        mac: String,
    ): List<StalkerCategory> {
        val body = call(portalUrl, mac, "type=itv&action=get_genres") ?: return emptyList()
        return jsList(body)
            .mapNotNull { obj ->
                val id = obj.str("id") ?: return@mapNotNull null
                StalkerCategory(id, TitleCleaner.clean(obj.str("title") ?: obj.str("name") ?: ""))
            }.filter { it.name.isNotEmpty() }
    }

    suspend fun liveChannels(
        portalUrl: String,
        mac: String,
    ): List<StalkerItem> {
        // Caminho rápido: todos os canais de uma vez (a maioria dos portais).
        val body = call(portalUrl, mac, "type=itv&action=get_all_channels")
        val all = if (body != null) parseItems(body, portalUrl) else emptyList()
        if (all.isNotEmpty()) return all
        // Reserva: lista ordenada paginada por gênero.
        return orderedList(portalUrl, mac, "type=itv&action=get_ordered_list&genre=*&force_ch_link_check=&fav=0&sortby=number")
    }

    // ---------- VOD / filmes ----------

    suspend fun vodCategories(
        portalUrl: String,
        mac: String,
    ): List<StalkerCategory> = categoriesOf(portalUrl, mac, "vod")

    suspend fun vodItems(
        portalUrl: String,
        mac: String,
    ): List<StalkerItem> =
        orderedList(
            portalUrl,
            mac,
            "type=vod&action=get_ordered_list&category=*&movie_id=0&season_id=0&episode_id=0&sortby=added",
        ).filterNot { it.isSeries }

    // ---------- Séries ----------

    suspend fun seriesCategories(
        portalUrl: String,
        mac: String,
    ): List<StalkerCategory> {
        val own = categoriesOf(portalUrl, mac, "series")
        return own.ifEmpty { vodCategories(portalUrl, mac) }
    }

    suspend fun seriesItems(
        portalUrl: String,
        mac: String,
    ): List<StalkerItem> {
        // Portal novo: tipo series próprio.
        val own =
            orderedList(
                portalUrl,
                mac,
                "type=series&action=get_ordered_list&category=*&movie_id=0&season_id=0&episode_id=0&sortby=added",
            )
        if (own.isNotEmpty()) return own
        // Portal clássico: série é VOD com is_series=1.
        return orderedList(
            portalUrl,
            mac,
            "type=vod&action=get_ordered_list&category=*&movie_id=0&season_id=0&episode_id=0&sortby=added",
        ).filter { it.isSeries }
    }

    /**
     * Temporadas/episódios de uma série: mapa temporada -> episódios.
     * Tenta o tipo series e cai pro VOD clássico (movie_id -> temporadas,
     * season_id -> episódios). Portal sem séries devolve mapa vazio.
     */
    suspend fun seriesEpisodes(
        portalUrl: String,
        mac: String,
        seriesId: String,
    ): Map<Int, List<StalkerEpisode>> {
        for (type in listOf("series", "vod")) {
            val seasons =
                orderedRaw(
                    portalUrl,
                    mac,
                    "type=$type&action=get_ordered_list&category=*&movie_id=${enc(seriesId)}&season_id=0&episode_id=0&sortby=added",
                )
            if (seasons.isEmpty()) continue
            val out = mutableMapOf<Int, MutableList<StalkerEpisode>>()
            for (seasonObj in seasons) {
                val seasonId = seasonObj.str("id") ?: continue
                val seasonNum =
                    seasonObj.str("season_number")?.toIntOrNull()
                        ?: Regex("""\d+""").find(seasonObj.str("name") ?: "")?.value?.toIntOrNull()
                        ?: 1
                // Algumas respostas já trazem os episódios como itens com cmd.
                val directCmd = seasonObj.str("cmd") ?: ""
                if (directCmd.isNotEmpty() && seasonObj.str("is_season") != "1") {
                    out.getOrPut(seasonNum) { mutableListOf() }.add(episodeOf(seasonObj, seasonNum, portalUrl))
                    continue
                }
                val episodes =
                    orderedRaw(
                        portalUrl,
                        mac,
                        "type=$type&action=get_ordered_list&category=*&movie_id=${enc(seriesId)}" +
                            "&season_id=${enc(seasonId)}&episode_id=0&sortby=added",
                    )
                for (epObj in episodes) {
                    out.getOrPut(seasonNum) { mutableListOf() }.add(episodeOf(epObj, seasonNum, portalUrl))
                }
            }
            if (out.isNotEmpty()) {
                return out.mapValues { (_, eps) -> eps.sortedBy { it.episodeNum } }
            }
        }
        return emptyMap()
    }

    private fun episodeOf(
        obj: JsonObject,
        seasonNum: Int,
        portalUrl: String,
    ): StalkerEpisode {
        val name = TitleCleaner.clean(obj.str("name") ?: obj.str("title") ?: "")
        val num =
            obj.str("episode_number")?.toIntOrNull()
                ?: obj.str("series_number")?.toIntOrNull()
                ?: Regex("""(\d+)\s*$""")
                    .find(name)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull()
                ?: 0
        return StalkerEpisode(
            id = obj.str("id") ?: "",
            name = name.ifEmpty { "Episódio $num" },
            season = seasonNum,
            episodeNum = num,
            cmd = obj.str("cmd") ?: "",
            plot = obj.str("description") ?: obj.str("plot"),
            image = absoluteLogo(portalUrl, obj.str("screenshot_uri") ?: obj.str("cover") ?: obj.str("logo")),
        )
    }

    // ---------- EPG curto ----------

    suspend fun shortEpg(
        portalUrl: String,
        mac: String,
        channelId: String,
        size: Int = 10,
    ): List<StalkerEpgItem> {
        val body =
            call(portalUrl, mac, "type=itv&action=get_short_epg&ch_id=${enc(channelId)}&size=$size")
                ?: return emptyList()
        return jsList(body)
            .map { obj ->
                StalkerEpgItem(
                    title = TitleCleaner.clean(obj.str("name") ?: obj.str("title") ?: ""),
                    description = obj.str("descr") ?: obj.str("description") ?: "",
                    startTimestamp = obj.str("start_timestamp")?.toLongOrNull() ?: 0,
                    stopTimestamp = obj.str("stop_timestamp")?.toLongOrNull() ?: obj.str("end_timestamp")?.toLongOrNull() ?: 0,
                )
            }.filter { it.title.isNotEmpty() }
    }

    // ---------- URL de reprodução ----------

    /**
     * URL utilizável a partir do cmd do item. Cmd direto ("ffmpeg http://…",
     * "ffrt http://…", URL pura) resolve na hora, SEM rede (zap rápido).
     * Cmd interno do portal (sem URL) pede create_link.
     */
    suspend fun resolvePlayUrl(
        portalUrl: String,
        mac: String,
        cmd: String,
        isVod: Boolean = false,
    ): String? {
        directUrlOf(cmd)?.let { return it }
        if (cmd.isBlank()) return null
        val type = if (isVod) "vod" else "itv"
        val body =
            call(
                portalUrl,
                mac,
                "type=$type&action=create_link&cmd=${enc(cmd)}&series=&forced_storage=" +
                    "&disable_ad=0&download=0&force_ch_link_check=0",
            ) ?: return null
        val js = jsObject(body) ?: return null
        val created = js.str("cmd") ?: js.str("url") ?: return null
        return directUrlOf(created) ?: created.takeIf { it.startsWith("http") }
    }

    companion object {
        private const val MAX_PAGES: Int = 200
        private const val ORDERED_CACHE_MS: Long = 60_000

        /** Extrai a URL de um cmd Stalker ("ffmpeg http://…" -> "http://…"). */
        fun directUrlOf(cmd: String?): String? {
            val c = (cmd ?: "").trim()
            if (c.isEmpty()) return null
            val start = c.indexOf("http://").takeIf { it >= 0 } ?: c.indexOf("https://").takeIf { it >= 0 } ?: return null
            return c
                .substring(start)
                .trim()
                .substringBefore(' ')
                .trim()
        }

        fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
    }

    // ---------- Leitura tolerante do JSON do portal ----------

    private suspend fun categoriesOf(
        portalUrl: String,
        mac: String,
        type: String,
    ): List<StalkerCategory> {
        val body = call(portalUrl, mac, "type=$type&action=get_categories") ?: return emptyList()
        return jsList(body)
            .mapNotNull { obj ->
                val id = obj.str("id") ?: return@mapNotNull null
                StalkerCategory(id, TitleCleaner.clean(obj.str("title") ?: obj.str("name") ?: ""))
            }.filter { it.name.isNotEmpty() }
    }

    /** Lista ordenada paginada (js.total_items/max_page_items/data). */
    private suspend fun orderedRaw(
        portalUrl: String,
        mac: String,
        query: String,
    ): List<JsonObject> =
        listMutex.withLock {
            val cacheKey = "${tokenKey(portalUrl, mac)}|$query"
            val cached = orderedCache[cacheKey]
            if (cached != null && System.currentTimeMillis() - cached.first < ORDERED_CACHE_MS) {
                return@withLock cached.second
            }
            val fresh = orderedRawUncached(portalUrl, mac, query)
            if (fresh.isNotEmpty()) orderedCache[cacheKey] = System.currentTimeMillis() to fresh
            fresh
        }

    private suspend fun orderedRawUncached(
        portalUrl: String,
        mac: String,
        query: String,
    ): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        var page = 1
        while (page <= MAX_PAGES) {
            val body = call(portalUrl, mac, "$query&p=$page") ?: break
            val root = parseRoot(body) ?: break
            val js = root["js"] as? JsonObject
            val data = (js?.get("data") as? JsonArray)?.mapNotNull { it as? JsonObject } ?: jsList(body)
            if (data.isEmpty()) break
            out.addAll(data)
            val total = js?.str("total_items")?.toIntOrNull() ?: out.size
            val perPage = js?.str("max_page_items")?.toIntOrNull() ?: data.size
            if (out.size >= total || data.size < perPage) break
            page++
        }
        return out
    }

    private suspend fun orderedList(
        portalUrl: String,
        mac: String,
        query: String,
    ): List<StalkerItem> = orderedRaw(portalUrl, mac, query).map { itemOf(it, portalUrl) }.filter { it.id.isNotEmpty() }

    private fun parseItems(
        body: String,
        portalUrl: String,
    ): List<StalkerItem> = jsList(body).map { itemOf(it, portalUrl) }.filter { it.id.isNotEmpty() }

    private fun itemOf(
        obj: JsonObject,
        portalUrl: String,
    ): StalkerItem =
        StalkerItem(
            id = obj.str("id") ?: "",
            name = TitleCleaner.clean(obj.str("name") ?: obj.str("title") ?: ""),
            categoryId = obj.str("tv_genre_id") ?: obj.str("category_id") ?: obj.str("genre_id") ?: "",
            logo = absoluteLogo(portalUrl, obj.str("logo") ?: obj.str("cover") ?: obj.str("screenshot_uri")),
            cmd = obj.str("cmd") ?: "",
            plot = obj.str("description") ?: obj.str("plot"),
            rating = obj.str("rating_imdb") ?: obj.str("rating_kinopoisk") ?: obj.str("rating"),
            year = obj.str("year"),
            isSeries = obj.str("is_series") == "1" || obj.str("is_series") == "true",
            epgChannelId = obj.str("xmltv_id") ?: obj.str("epg_id"),
        )

    /** Logo relativo do portal vira URL absoluta. */
    private fun absoluteLogo(
        portalUrl: String,
        logo: String?,
    ): String? {
        val l = logo?.trim().orEmpty()
        if (l.isEmpty()) return null
        if (l.startsWith("http://") || l.startsWith("https://")) return l
        val b = base(portalUrl)
        return if (l.startsWith("/")) {
            val schemeEnd = b.indexOf("://")
            val hostEnd = if (schemeEnd >= 0) b.indexOf('/', schemeEnd + 3) else -1
            val origin = if (hostEnd >= 0) b.substring(0, hostEnd) else b
            origin + l
        } else {
            "$b/$l"
        }
    }

    private fun parseRoot(body: String): JsonObject? = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun jsObject(body: String): JsonObject? {
        val root = parseRoot(body) ?: return null
        return (root["js"] as? JsonObject) ?: root
    }

    /** Lista do portal: js.data[], js[] ou raiz[] — o que vier. */
    private fun jsList(body: String): List<JsonObject> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val array: JsonArray? =
            when (root) {
                is JsonArray -> root
                is JsonObject -> {
                    val js = root["js"]
                    when (js) {
                        is JsonArray -> js
                        is JsonObject -> (js["data"] as? JsonArray) ?: (js["items"] as? JsonArray)
                        else -> root["data"] as? JsonArray
                    }
                }
                else -> null
            }
        return array?.mapNotNull { it as? JsonObject } ?: emptyList()
    }

    /** Campo como texto, venha número, texto ou booleano no JSON. */
    private fun JsonObject.str(key: String): String? {
        val el: JsonElement = this[key] ?: return null
        val prim = el as? JsonPrimitive ?: return null
        if (prim.content == "null") return null
        return prim.content.takeIf { it.isNotEmpty() }
    }
}
