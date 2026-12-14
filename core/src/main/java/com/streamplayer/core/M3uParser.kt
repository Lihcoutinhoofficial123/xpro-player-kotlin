package com.streamplayer.core

/** Canal/item vindo de uma playlist M3U/M3U8 (get.php do painel ou lista colada/importada). */
data class M3uEntry(
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "",
    val tvgId: String = "",
    val tvgChno: String = "",
    // v2.3 (M3U genérico): atributos extras que as listas reais trazem.
    val tvgName: String = "",
    // #EXTVLCOPT:http-user-agent / http-referrer — alguns servidores só
    // entregam o stream com esses cabeçalhos.
    val userAgent: String = "",
    val referrer: String = "",
    // Duração declarada no #EXTINF (segundos; -1 = ao vivo/desconhecida).
    val durationSec: Long = -1,
)

/** Playlist M3U inteira: itens + URL do guia XMLTV declarado no cabeçalho. */
data class M3uPlaylist(
    val entries: List<M3uEntry> = emptyList(),
    // x-tvg-url / url-tvg do #EXTM3U — fonte de EPG pros tvg-id dos canais.
    val epgUrl: String = "",
)

/**
 * Parser M3U puro: lê #EXTINF com atributos (tvg-id, tvg-logo, tvg-chno, group-title)
 * seguido da URL. Tolera linhas em branco, #EXTVLCOPT e URLs com espaços nas bordas.
 *
 * v2.3 (M3U genérico): também lê o cabeçalho #EXTM3U (x-tvg-url pro EPG),
 * tvg-name, duração e os cabeçalhos #EXTVLCOPT (user-agent/referrer) que
 * valem pro item seguinte. Título sai limpo (sem "- " pendurado na frente).
 */
object M3uParser {
    fun parse(content: String): List<M3uEntry> = parsePlaylist(content).entries

    fun parsePlaylist(content: String): M3uPlaylist {
        val out = mutableListOf<M3uEntry>()
        var epgUrl = ""
        var pending: M3uEntry? = null
        var pendingUserAgent = ""
        var pendingReferrer = ""
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    epgUrl = attr(line, "x-tvg-url").ifEmpty { attr(line, "url-tvg") }
                }
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val comma = findNameComma(line)
                    val head = if (comma >= 0) line.substring(0, comma) else line
                    val name = if (comma >= 0) line.substring(comma + 1).trim() else ""
                    pending =
                        M3uEntry(
                            name = TitleCleaner.clean(name),
                            url = "",
                            logo = attr(head, "tvg-logo"),
                            group = TitleCleaner.clean(attr(head, "group-title")),
                            tvgId = attr(head, "tvg-id"),
                            tvgChno = attr(head, "tvg-chno"),
                            tvgName = attr(head, "tvg-name"),
                            durationSec = durationOf(head),
                        )
                    pendingUserAgent = ""
                    pendingReferrer = ""
                }
                line.startsWith("#EXTVLCOPT", ignoreCase = true) -> {
                    val opt = line.substringAfter(':', "").trim()
                    when {
                        opt.startsWith("http-user-agent=", ignoreCase = true) ->
                            pendingUserAgent = opt.substringAfter('=').trim()
                        opt.startsWith("http-referrer=", ignoreCase = true) ->
                            pendingReferrer = opt.substringAfter('=').trim()
                    }
                }
                line.startsWith("#EXTGRP", ignoreCase = true) -> {
                    // Grupo declarado em linha própria (listas antigas).
                    val grp = TitleCleaner.clean(line.substringAfter(':', "").trim())
                    pending = pending?.copy(group = grp)
                }
                line.startsWith("#") -> Unit // outras diretivas são ignoradas
                else -> {
                    val p = pending
                    if (p != null) {
                        out.add(
                            p.copy(
                                url = line,
                                name = p.name.ifEmpty { TitleCleaner.clean(p.tvgName).ifEmpty { line } },
                                userAgent = pendingUserAgent,
                                referrer = pendingReferrer,
                            ),
                        )
                        pending = null
                    } else {
                        out.add(M3uEntry(name = line, url = line))
                    }
                    pendingUserAgent = ""
                    pendingReferrer = ""
                }
            }
        }
        return M3uPlaylist(out, epgUrl)
    }

    /** Duração do #EXTINF:<segundos> (pode vir "-1" ou "3600"). */
    private fun durationOf(head: String): Long {
        val after = head.substringAfter(":", "").trimStart()
        val token = after.takeWhile { it.isDigit() || it == '-' || it == '.' }
        return token.toDoubleOrNull()?.toLong() ?: -1
    }

    /** A vírgula que separa os atributos do nome é a primeira FORA de aspas. */
    private fun findNameComma(line: String): Int {
        var inQuotes = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '"') {
                inQuotes = !inQuotes
            } else if (c == ',' && !inQuotes) {
                return i
            }
        }
        return -1
    }

    private fun attr(
        head: String,
        key: String,
    ): String {
        val idx = head.indexOf("$key=", ignoreCase = true)
        if (idx < 0) return ""
        var i = idx + key.length + 1
        if (i >= head.length) return ""
        return if (head[i] == '"') {
            val end = head.indexOf('"', i + 1)
            if (end < 0) "" else head.substring(i + 1, end)
        } else {
            var end = i
            while (end < head.length && !head[end].isWhitespace() && head[end] != ',') end++
            head.substring(i, end)
        }
    }
}

/** Episódio reconhecido num título de série ("Nome S01 E02", "Nome 1x02"). */
data class SeriesEpisodeRef(
    val seriesName: String,
    val season: Int,
    val episode: Int,
)

/**
 * Classificação de itens de M3U genérico em ao vivo / filme / série (v2.3).
 * A lista genérica não separa as seções: a decisão usa, nesta ordem, o
 * caminho da URL (/live/, /movie/, /series/), o padrão SxxExx do título,
 * o nome do grupo e a extensão do arquivo. Na dúvida, AO VIVO (é o que a
 * maioria das playlists genéricas é, e canal no lugar errado é menos pior
 * que filme sumindo da grade de canais).
 */
object M3uClassifier {
    private val EPISODE_PATTERNS =
        listOf(
            Regex("""^(.*?)[\s._-]*[Ss](\d{1,2})[\s._-]*[Ee](\d{1,3})\b"""),
            Regex("""^(.*?)[\s._-]+(\d{1,2})x(\d{1,3})\b"""),
            Regex("""^(.*?)[\s._-]*[Tt]emporada\s*(\d{1,2})[\s._-]*[Ee]pis[oó]dio\s*(\d{1,3})\b""", RegexOption.IGNORE_CASE),
        )

    private val SERIES_GROUP_TOKENS =
        listOf("serie", "séries", "series", "temporada", "season", "novela", "anime", "animes")
    private val MOVIE_GROUP_TOKENS =
        listOf("filme", "filmes", "movie", "movies", "vod", "cinema", "lancamento", "lançamento")
    private val LIVE_GROUP_TOKENS =
        listOf("canal", "canais", "tv", "live", "ao vivo", "aberto", "esporte", "noticias", "notícias", "radio", "rádio")

    /** Reconhece "S01E02"/"1x02" no título e devolve série/temporada/episódio. */
    fun episodeRef(name: String): SeriesEpisodeRef? {
        val clean = TitleCleaner.clean(name)
        for (pattern in EPISODE_PATTERNS) {
            val m = pattern.find(clean) ?: continue
            val series = TitleCleaner.clean(m.groupValues[1].trim(' ', '-', '_', '.', '|'))
            val season = m.groupValues[2].toIntOrNull() ?: continue
            val episode = m.groupValues[3].toIntOrNull() ?: continue
            if (series.isNotEmpty()) return SeriesEpisodeRef(series, season, episode)
        }
        return null
    }

    fun classify(entry: M3uEntry): StreamKind {
        val byUrl = StreamClassifier.classify(entry.url)
        if (byUrl == StreamKind.SERIES) return StreamKind.SERIES
        if (episodeRef(entry.name) != null) return StreamKind.SERIES
        val group = entry.group.lowercase()
        val groupKind =
            when {
                SERIES_GROUP_TOKENS.any { group.contains(it) } -> StreamKind.SERIES
                MOVIE_GROUP_TOKENS.any { group.contains(it) } -> StreamKind.MOVIE
                LIVE_GROUP_TOKENS.any { group.contains(it) } -> StreamKind.LIVE
                else -> null
            }
        if (groupKind != null) {
            // Grupo manda, exceto quando a URL é claramente um arquivo de
            // vídeo e o grupo diz "ao vivo" (lista mal agrupada).
            return if (groupKind == StreamKind.LIVE && byUrl == StreamKind.MOVIE && entry.durationSec > 0) {
                StreamKind.MOVIE
            } else {
                groupKind
            }
        }
        return when (byUrl) {
            StreamKind.MOVIE -> StreamKind.MOVIE
            else -> StreamKind.LIVE
        }
    }
}
