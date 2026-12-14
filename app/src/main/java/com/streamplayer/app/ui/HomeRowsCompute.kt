package com.streamplayer.app.ui

import com.streamplayer.app.integrations.SeriesItemDto
import com.streamplayer.app.integrations.VodStreamDto
import com.streamplayer.app.integrations.db.FavoriteEntity
import com.streamplayer.app.integrations.db.ResumeEntity
import com.streamplayer.core.TitleCleaner

/** Itens pegos de cada tipo (filme/série) antes de intercalar. */
private const val ROW_PICK: Int = 10

/** Teto da fileira intercalada exibida na Home. */
private const val ROW_LIMIT: Int = 15

/** Ano = 4 primeiros caracteres da data de lançamento. */
private const val YEAR_CHARS: Int = 4

/*
 * Derivações das fileiras da Home que dependem do catálogo INTEIRO
 * (v2.5). Funções puras, chamadas FORA da main thread
 * (Dispatchers.Default via produceState na HomeScreen).
 *
 * Causa do travamento da v2.4 no aparelho (relatório 2026-12-10
 * 17:43, Home sem responder >5s ao abrir): estas derivações rodavam
 * dentro de `remember` na composição — ou seja, na main thread — e o
 * casamento do Top 10 TMDB varria filmes+séries pra CADA um dos 10
 * títulos chamando TitleCleaner.clean em cada item (10 × catálogo).
 * Com catálogo real grande (dezenas de milhares) e reexecução a cada
 * emissão cache → rede, a main ficava bloqueada por segundos seguidos.
 * No portão AVD o catálogo fictício tinha 30+30 itens: invisível.
 * Agora: índice de títulos montado UMA vez (O(N)) e tudo fora da main.
 */

/** Fileiras derivadas da Home calculadas juntas, fora da main thread. */
internal data class HomeDerivedRows(
    val top10: List<HomeRowItem>,
    val paraVoce: List<HomeRowItem>,
    val recentes: List<HomeRowItem>,
)

/**
 * Casa o ranking do TMDB com a lista pelo título limpo (ordem do
 * Willian, v2.6): o TMDB serve pra RANKING (quem está melhor
 * escalado na semana), mas SÓ entra na fileira o que EXISTE na lista
 * dele — filme que nem lançou/não está no catálogo não aparece.
 * Sem correspondência, fora. Primeiro item da lista com o título
 * vence, filme tem prioridade sobre série, sem repetir o mesmo item.
 */
internal fun matchTmdbTop10(
    tmdbTop: List<TmdbUi.TopItem>,
    movies: List<VodStreamDto>,
    series: List<SeriesItemDto>,
): List<HomeRowItem> {
    if (tmdbTop.isEmpty()) return emptyList()
    val movieByTitle = HashMap<String, VodStreamDto>(movies.size)
    for (movie in movies) {
        movieByTitle.putIfAbsent(TitleCleaner.clean(movie.name).lowercase(), movie)
    }
    val seriesByTitle = HashMap<String, SeriesItemDto>(series.size)
    for (show in series) {
        seriesByTitle.putIfAbsent(TitleCleaner.clean(show.name).lowercase(), show)
    }
    val seen = HashSet<String>()
    return tmdbTop.mapNotNull { top ->
        val norm = TitleCleaner.clean(top.title).lowercase()
        val movie = movieByTitle[norm]
        val show = if (movie == null) seriesByTitle[norm] else null
        when {
            movie != null && seen.add("movie:${movie.streamId}") ->
                HomeRowItem(
                    TitleCleaner.clean(movie.name),
                    movie.streamIcon ?: top.posterUrl,
                    "movie",
                    movie.streamId.toString(),
                    movie.accountKey,
                    movie.sourceId.toString(),
                )
            show != null && seen.add("series:${show.seriesId}") ->
                HomeRowItem(
                    TitleCleaner.clean(show.name),
                    show.cover ?: top.posterUrl,
                    "series",
                    show.seriesId.toString(),
                    show.accountKey,
                    show.sourceId.toString(),
                )
            else -> null
        }
    }
}

/**
 * "Para você" pelo HISTÓRICO de uso: categorias do que a pessoa
 * favoritou e do que está continuando assistindo puxam títulos
 * parecidos (por nota), fora os já assistidos/favoritados. Sem
 * histórico, cai na fileira padrão [fallback].
 */
internal fun paraVoceRow(
    favorites: List<FavoriteEntity>,
    resume: List<ResumeEntity>,
    movies: List<VodStreamDto>,
    series: List<SeriesItemDto>,
    fallback: List<HomeRowItem>,
): List<HomeRowItem> {
    val favMovieIds =
        favorites.filter { it.kind == "movie" }.map { "${it.accountKey}|${it.itemId}" }.toSet()
    val favSeriesIds =
        favorites.filter { it.kind == "series" }.map { "${it.accountKey}|${it.itemId}" }.toSet()
    val resumeMovieIds =
        resume.filter { it.kind == "movie" }.map { "${it.accountKey}|${it.itemId}" }.toSet()
    val resumeSeriesIds =
        resume.mapNotNull { r -> r.seriesId?.let { "${r.accountKey}|$it" } }.toSet()
    val movieCats =
        movies
            .filter { "${it.accountKey}|${it.sourceId}" in favMovieIds || "${it.accountKey}|${it.sourceId}" in resumeMovieIds }
            .mapNotNull { it.categoryId }
            .toSet()
    val seriesCats =
        series
            .filter { "${it.accountKey}|${it.sourceId}" in favSeriesIds || "${it.accountKey}|${it.sourceId}" in resumeSeriesIds }
            .mapNotNull { it.categoryId }
            .toSet()
    if (movieCats.isEmpty() && seriesCats.isEmpty()) return fallback
    val moviePicks =
        movies
            .filter {
                it.categoryId in movieCats &&
                    "${it.accountKey}|${it.sourceId}" !in favMovieIds &&
                    "${it.accountKey}|${it.sourceId}" !in resumeMovieIds
            }.sortedByDescending { it.rating?.toDoubleOrNull() ?: 0.0 }
            .take(ROW_PICK)
            .map { HomeRowItem(TitleCleaner.clean(it.name), it.streamIcon, "movie", it.streamId.toString()) }
    val seriesPicks =
        series
            .filter {
                it.categoryId in seriesCats &&
                    "${it.accountKey}|${it.sourceId}" !in favSeriesIds &&
                    "${it.accountKey}|${it.sourceId}" !in resumeSeriesIds
            }.sortedByDescending { it.rating?.toDoubleOrNull() ?: 0.0 }
            .take(ROW_PICK)
            .map { HomeRowItem(TitleCleaner.clean(it.name), it.cover, "series", it.seriesId.toString()) }
    val mixed = interleave(moviePicks, seriesPicks)
    return if (mixed.isEmpty()) fallback else mixed.take(ROW_LIMIT)
}

/** Intercala filme/série pra fileira não virar bloco de um tipo só. */
private fun interleave(
    movies: List<HomeRowItem>,
    series: List<HomeRowItem>,
): List<HomeRowItem> {
    val mixed = mutableListOf<HomeRowItem>()
    for (i in 0 until maxOf(movies.size, series.size)) {
        movies.getOrNull(i)?.let { mixed += it }
        series.getOrNull(i)?.let { mixed += it }
    }
    return mixed
}

/**
 * Recém-adicionados INCLUINDO séries: filmes pelo campo "added" do
 * painel; séries pela data de lançamento informada (o painel não
 * manda "added" pra série) — intercalados, mais novos primeiro.
 */
internal fun recentesRow(
    movies: List<VodStreamDto>,
    series: List<SeriesItemDto>,
    fallback: List<HomeRowItem>,
): List<HomeRowItem> {
    val moviePicks =
        movies
            .map { it to (it.added?.toLongOrNull() ?: 0L) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(ROW_PICK)
            .map { HomeRowItem(TitleCleaner.clean(it.first.name), it.first.streamIcon, "movie", it.first.streamId.toString()) }
    val seriesPicks =
        series
            .map { it to (it.releaseDate?.take(YEAR_CHARS)?.toLongOrNull() ?: 0L) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(ROW_PICK)
            .map { HomeRowItem(TitleCleaner.clean(it.first.name), it.first.cover, "series", it.first.seriesId.toString()) }
    val mixed = interleave(moviePicks, seriesPicks)
    return if (mixed.isEmpty()) fallback else mixed.take(ROW_LIMIT)
}
