package com.streamplayer.core

/**
 * Montagem de URLs do Xtream Codes — lógica pura, espelho do app atual (nUrl + builders).
 *
 * Regras herdadas do app atual:
 * - O usuário pode digitar o host curto ("vokis.online") ou completo; o app completa o endereço.
 * - Nada de servidor fixo: qualquer host http/https funciona.
 * - No app nativo NÃO há bloqueio de conteúdo misto (isso era limitação da página web),
 *   então o esquema digitado é respeitado; se o usuário não digitar esquema, assume https
 *   e a camada de rede tenta http uma vez em caso de falha (mesmo comportamento do APK atual).
 */
object XtreamUrls {
    /** Normaliza o host digitado: trim, adiciona esquema se faltar, remove barras finais. */
    fun normalizeHostInput(raw: String?): String {
        var s = (raw ?: "").trim()
        if (s.isEmpty()) return ""
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "https://$s"
        }
        return s.trimEnd('/')
    }

    /**
     * Candidatos de host pra tentar na ordem: o normalizado e, se for https,
     * a variante http (servidores só-http existem — o APK atual faz essa segunda tentativa).
     */
    fun hostCandidates(normalized: String): List<String> {
        if (normalized.isEmpty()) return emptyList()
        return if (normalized.startsWith("https://", ignoreCase = true)) {
            listOf(normalized, "http://" + normalized.substring("https://".length))
        } else {
            listOf(normalized)
        }
    }

    /** Percent-encode pra segmentos de caminho (usuário/senha vão no caminho nas URLs de stream). */
    fun encodePathSegment(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
                sb.append(ch)
            } else {
                sb.append('%').append(c.toString(16).uppercase().padStart(2, '0'))
            }
        }
        return sb.toString()
    }

    /** Percent-encode pra query (equivalente ao encodeURIComponent do app atual). */
    fun encodeQuery(s: String): String = encodePathSegment(s)

    fun apiBase(
        host: String,
        user: String,
        pass: String,
    ): String = "$host/player_api.php?username=${encodeQuery(user)}&password=${encodeQuery(pass)}"

    fun actionUrl(
        host: String,
        user: String,
        pass: String,
        action: String,
        extra: Map<String, String> = emptyMap(),
    ): String {
        val sb = StringBuilder(apiBase(host, user, pass)).append("&action=").append(action)
        for ((k, v) in extra) {
            sb
                .append('&')
                .append(k)
                .append('=')
                .append(encodeQuery(v))
        }
        return sb.toString()
    }

    /**
     * Ao vivo: {h}/live/{u}/{p}/{stream_id}.{ext} — a extensão é a configuração
     * "formato dos canais ao vivo" (HLS = m3u8, padrão; MPEG-TS = ts), igual à
     * opção que o Willian usa nas outras plataformas.
     */
    fun liveUrl(
        host: String,
        user: String,
        pass: String,
        streamId: String,
        extension: String = "m3u8",
    ): String {
        val ext = extension.trim().trimStart('.').ifEmpty { "m3u8" }
        return "$host/live/${encodePathSegment(user)}/${encodePathSegment(pass)}/$streamId.$ext"
    }

    /** Filme: {h}/movie/{u}/{p}/{id}.{ext} — ext vem do container_extension ou da URL original. */
    fun movieUrl(
        host: String,
        user: String,
        pass: String,
        vodId: String,
        containerExtension: String?,
    ): String {
        val ext = (containerExtension ?: "").trim().trimStart('.').ifEmpty { "mp4" }
        return "$host/movie/${encodePathSegment(user)}/${encodePathSegment(pass)}/$vodId.$ext"
    }

    /** Episódio: {h}/series/{u}/{p}/{episode_id}.{ext} */
    fun seriesUrl(
        host: String,
        user: String,
        pass: String,
        episodeId: String,
        extension: String?,
    ): String {
        val ext = (extension ?: "").trim().trimStart('.').ifEmpty { "mp4" }
        return "$host/series/${encodePathSegment(user)}/${encodePathSegment(pass)}/$episodeId.$ext"
    }

    /** Guia XMLTV do painel: {h}/xmltv.php?username=..&password=.. */
    fun xmltvUrl(
        host: String,
        user: String,
        pass: String,
    ): String = "$host/xmltv.php?username=${encodeQuery(user)}&password=${encodeQuery(pass)}"

    /**
     * Catch-up (timeshift) do painel, igual ao v41:
     * {h}/timeshift/{u}/{p}/{duraçãoMin}/{yyyy-MM-dd:HH-mm}/{stream_id}.m3u8
     * [startStamp] já formatado no fuso do aparelho por quem chama.
     */
    fun catchupUrl(
        host: String,
        user: String,
        pass: String,
        streamId: String,
        durationMin: Long,
        startStamp: String,
    ): String {
        val dur = durationMin.coerceAtLeast(1)
        return "$host/timeshift/${encodePathSegment(user)}/${encodePathSegment(pass)}/$dur/$startStamp/$streamId.m3u8"
    }

    /** URL de playlist M3U do painel (usada em "múltiplas listas" e importação). */
    fun m3uPlaylistUrl(
        host: String,
        user: String,
        pass: String,
    ): String = "$host/get.php?username=${encodeQuery(user)}&password=${encodeQuery(pass)}&type=m3u_plus&output=ts"

    /**
     * Vencimento da conta (user_info.exp_date da autenticação, v2.3).
     * O painel manda epoch em SEGUNDOS como texto ("1735689600"); alguns
     * mandam data ("2026-12-31 23:59:59" ou "31/12/2026") e os sem
     * vencimento mandam null/"0"/"". Devolve epoch em segundos ou null.
     * Data sem fuso é lida como UTC — é só exibição ("vence em …"), um
     * dia de folga não muda a decisão do cliente.
     */
    fun parseExpDateEpochSeconds(raw: String?): Long? {
        val t = (raw ?: "").trim()
        if (t.isEmpty() || t == "0" || t.equals("null", ignoreCase = true)) return null
        t.toLongOrNull()?.let { value ->
            return when {
                value <= 0 -> null
                // Alguns painéis mandam milissegundos.
                value > MILLIS_THRESHOLD -> value / 1000
                else -> value
            }
        }
        val patterns =
            listOf(
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd",
                "dd/MM/yyyy HH:mm:ss",
                "dd/MM/yyyy",
            )
        for (pattern in patterns) {
            val parsed =
                runCatching {
                    val format = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                    format.timeZone = java.util.TimeZone.getTimeZone("UTC")
                    format.isLenient = false
                    format.parse(t)?.time
                }.getOrNull()
            if (parsed != null && parsed > 0) return parsed / 1000
        }
        return null
    }

    // Acima disto o número só pode ser milissegundos (ano 33658 em segundos).
    private const val MILLIS_THRESHOLD: Long = 100_000_000_000L
}
