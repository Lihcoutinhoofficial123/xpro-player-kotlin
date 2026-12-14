package com.streamplayer.core

enum class StreamKind { LIVE, MOVIE, SERIES, UNKNOWN }

/** Classificação de URLs de stream — espelho das regras do app atual. */
object StreamClassifier {
    private val VIDEO_EXT = setOf("mp4", "mkv", "avi", "mov", "ts", "m2ts", "wmv", "flv", "webm", "mpg", "mpeg", "3gp")

    /** Extensão do arquivo da URL (sem ponto, minúscula) ou "" se não houver. */
    fun extFromUrl(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        val clean = url.substringBefore('?').substringBefore('#')
        val dot = clean.lastIndexOf('.')
        if (dot < 0) return ""
        val slash = clean.lastIndexOf('/')
        if (dot < slash) return ""
        val ext = clean.substring(dot + 1).lowercase()
        return if (ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) ext else ""
    }

    fun classify(url: String?): StreamKind {
        if (url.isNullOrEmpty()) return StreamKind.UNKNOWN
        val ul = url.lowercase()
        return when {
            ul.contains("/series/") || ul.contains("/serie/") -> StreamKind.SERIES
            ul.contains("/movie/") || ul.contains("/movies/") || ul.contains("/vod/") -> StreamKind.MOVIE
            ul.contains("/live/") -> StreamKind.LIVE
            extFromUrl(ul) in VIDEO_EXT -> StreamKind.MOVIE
            ul.contains(".m3u8") -> StreamKind.LIVE
            else -> StreamKind.UNKNOWN
        }
    }

    /** Extrai o id numérico do stream de URLs Xtream (…/12345.mp4, …/678.m3u8). */
    fun streamIdFromUrl(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        val m = Regex("""/(\d+)\.(?:mp4|mkv|ts|m3u8)(?:[?#]|$)""", RegexOption.IGNORE_CASE).find(url)
        return m?.groupValues?.get(1)
    }

    /** Troca .ts por .m3u8 (o endereço .ts do Xtream existe também em .m3u8 — regra do cast/app atual). */
    fun tsToM3u8(url: String): String = url.replace(Regex("""\.ts(\?|#|$)""", RegexOption.IGNORE_CASE), ".m3u8$1")

    fun isHls(url: String?): Boolean = url?.lowercase()?.contains(".m3u8") == true

    private val ADULT_TOKENS = setOf("xxx", "adult", "adulto", "adultos", "porn", "porno", "erotic", "erotico", "erotica", "sex")

    /**
     * Rótulo (nome de categoria/canal) com cara de conteúdo adulto.
     * Comparação por TOKENS pra não marcar "Essex" ou "Middlesex" por causa de "sex".
     */
    fun isAdultLabel(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val raw = text.lowercase()
        if (raw.contains("18+") || raw.contains("+18")) return true
        val tokens = raw.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        return tokens.any { it in ADULT_TOKENS }
    }
}
