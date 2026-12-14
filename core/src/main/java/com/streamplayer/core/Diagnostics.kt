package com.streamplayer.core

/**
 * Diagnóstico da v2.2 — lógica pura do relatório de erro.
 *
 * A v2.1 falhou no aparelho do Willian sem deixar prova (logcat inacessível
 * daqui). A v2.2 captura a prova NO aparelho: crash, erro do player e
 * travamento viram um relatório em texto, mostrado na abertura seguinte pra
 * ele tirar print e mandar. Aqui ficam só as decisões e a formatação —
 * testáveis sem Android.
 *
 * REGRA DE SEGURANÇA: relatório NUNCA contém URL de stream (a URL Xtream
 * carrega usuário e senha). Só formato/extensão e contexto seguro.
 */
object Diagnostics {
    /** Cabeçalho que marca um relatório pendente no arquivo interno. */
    const val REPORT_HEADER: String = "X PRO — RELATÓRIO DE ERRO"

    /**
     * Payload do envio direto de log (v2.10, ideia do Willian): mesmo
     * formato do coletor da Roku — JSON com "entries". Sanitiza URL de
     * cada linha (credencial nunca sai do aparelho) e escapa o JSON.
     */
    fun logPayloadJson(app: String, report: String): String {
        fun esc(t: String): String =
            t.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", " ").replace("\r", " ")
        val entries = report.lineSequence().map { it.replace(Regex("https?://\\S+"), "[endereço do servidor]") }.filter { it.isNotBlank() }
            .joinToString(",") { "\"" + esc(it) + "\"" }
        return "{\"app\":\"" + esc(app) + "\",\"entries\":[" + entries + "]}"
    }

    /** Limite da vigia de travamento da thread principal (ms sem responder). */
    const val UI_STALL_THRESHOLD_MS: Long = 5_000

    /** Limite pra considerar a reprodução congelada (ms sem a posição andar). */
    const val PLAYBACK_STALL_THRESHOLD_MS: Long = 6_000

    /** O texto guardado é um relatório pendente válido pra mostrar na abertura? */
    fun isPendingReport(text: String?): Boolean = !text.isNullOrBlank() && text.startsWith(REPORT_HEADER)

    /** A thread principal parou de responder? (heartbeat velho demais) */
    fun isUiStalled(
        lastHeartbeatMs: Long,
        nowMs: Long,
        thresholdMs: Long = UI_STALL_THRESHOLD_MS,
    ): Boolean = lastHeartbeatMs > 0 && nowMs - lastHeartbeatMs > thresholdMs

    /**
     * A reprodução congelou? Só conta tocando de verdade: play ligado, sem
     * buffering, e a posição parada além do limite. Pausado ou carregando
     * nunca é "congelado".
     */
    fun isPlaybackStalled(
        playWhenReady: Boolean,
        buffering: Boolean,
        msSincePositionAdvanced: Long,
        thresholdMs: Long = PLAYBACK_STALL_THRESHOLD_MS,
    ): Boolean = playWhenReady && !buffering && msSincePositionAdvanced > thresholdMs

    /** Buffering longo demais sem a posição andar também é congelamento (v2.8). */
    const val BUFFERING_STALL_THRESHOLD_MS: Long = 12_000

    /** Carregando há tempo demais tocando: recupera em vez de esperar pra sempre. */
    fun isBufferingStalled(
        playWhenReady: Boolean,
        buffering: Boolean,
        msSincePositionAdvanced: Long,
        thresholdMs: Long = BUFFERING_STALL_THRESHOLD_MS,
    ): Boolean = playWhenReady && buffering && msSincePositionAdvanced > thresholdMs

    /**
     * Linha da trilha de uso (v2.8, ordem do Willian: o relatório mostra
     * TUDO — cada seleção, cada rolada, cada aba). Sanitiza URL (credencial
     * da lista nunca entra) e corta o detalhe.
     */
    fun formatTraceEntry(
        timestamp: String,
        screen: String,
        category: String,
        detail: String,
    ): String {
        val safe = detail.replace(Regex("https?://\\S+"), "[endereço do servidor]").trim().take(160)
        return "[$timestamp] $category · $screen" + if (safe.isEmpty()) "" else " — $safe"
    }

    /** Teto de recargas do item (reconexão de verdade) por conteúdo. */
    const val MAX_RECOVERY_RELOADS: Int = 2

    /** Estágio da recuperação automática do vigia de reprodução congelada. */
    enum class RecoveryAction {
        /** Ao vivo: pular pra borda ao vivo no MESMO motor (sem reconstruir). */
        SEEK_TO_EDGE,

        /** Recarregar o item (ao vivo, na borda) — reconexão de verdade. */
        RELOAD_ITEM,

        /** Reconstruir o motor em Hardware com teto de trilha (4K → 1080p). */
        REBUILD_HARDWARE,

        /** Reconstruir em Software (FFmpeg) — SÓ com erro de decoder. */
        SOFTWARE_REBUILD,

        /** Tentativas esgotadas neste conteúdo: avisa na tela, sem loop. */
        GIVE_UP,
    }

    /** O que já foi tentado neste conteúdo + o contexto da falha. */
    data class RecoveryContext(
        val isLive: Boolean,
        val decoderError: Boolean,
        val seekEdgeTried: Boolean = false,
        val reloadAttempts: Int = 0,
        val hardwareRebuildTried: Boolean = false,
        val softwareTried: Boolean = false,
        val alreadySoftware: Boolean = false,
    )

    /**
     * Próximo estágio da recuperação (v2.9).
     *
     * A v2.3 reconstruía em Software como PRIMEIRO passo pra qualquer
     * congelamento — num canal 4K o FFmpeg não sustenta e o congelamento
     * (às vezes falso, ver PlaybackStallDetector) virava real. Agora:
     * - AO VIVO: borda no mesmo motor → recarregar na borda → reconstruir
     *   Hardware com teto de trilha → (só se foi erro de decoder) Software
     *   por último → desiste avisando na tela. Software NUNCA é o 1º passo
     *   ao vivo.
     * - VOD com erro de decoder: Software primeiro (o clássico que salva
     *   AC3/DTS e codec exótico), depois recargas.
     * - VOD congelado sem erro de decoder: recarregar → Hardware → desiste.
     *   Software só entra com erro de decoder de verdade.
     */
    fun nextRecoveryAction(context: RecoveryContext): RecoveryAction =
        when {
            context.isLive && !context.seekEdgeTried -> RecoveryAction.SEEK_TO_EDGE
            !context.isLive && context.decoderError && !context.softwareTried && !context.alreadySoftware ->
                RecoveryAction.SOFTWARE_REBUILD
            context.reloadAttempts < MAX_RECOVERY_RELOADS -> RecoveryAction.RELOAD_ITEM
            !context.hardwareRebuildTried -> RecoveryAction.REBUILD_HARDWARE
            context.decoderError && !context.softwareTried && !context.alreadySoftware ->
                RecoveryAction.SOFTWARE_REBUILD
            else -> RecoveryAction.GIVE_UP
        }

    /**
     * "Sem primeiro frame" só é defeito se o conteúdo TEM trilha de vídeo:
     * rádio (só áudio) nunca renderiza frame e não pode disparar a
     * recuperação. [hasVideoTrack] null = trilhas ainda não conhecidas —
     * nesse caso não acusa (espera a prova).
     */
    fun isNoFirstFrameStall(
        ready: Boolean,
        playWhenReady: Boolean,
        firstFrameRendered: Boolean,
        hasVideoTrack: Boolean?,
        msSinceLoad: Long,
        thresholdMs: Long = PLAYBACK_STALL_THRESHOLD_MS,
    ): Boolean =
        ready &&
            playWhenReady &&
            !firstFrameRendered &&
            hasVideoTrack == true &&
            msSinceLoad > thresholdMs

    /**
     * Painel "Stats" do player em texto (decoder, resolução, bitrate,
     * buffer, formato) — NUNCA inclui URL/credencial, igual ao relatório.
     */
    fun formatPlayerStats(
        videoDecoder: String?,
        audioDecoder: String?,
        videoWidth: Int,
        videoHeight: Int,
        videoBitrateBps: Int,
        audioBitrateBps: Int,
        bufferedMs: Long,
        streamFormat: String,
        playbackSpeed: Float,
    ): String =
        buildString {
            appendLine("Formato: $streamFormat")
            appendLine(
                "Vídeo: " +
                    if (videoWidth > 0 && videoHeight > 0) "$videoWidth×$videoHeight" else "—",
            )
            appendLine("Decoder de vídeo: ${decoderLabel(videoDecoder)}")
            appendLine("Decoder de áudio: ${decoderLabel(audioDecoder)}")
            appendLine("Bitrate de vídeo: ${bitrateLabel(videoBitrateBps)}")
            appendLine("Bitrate de áudio: ${bitrateLabel(audioBitrateBps)}")
            appendLine("Buffer à frente: ${bufferedMs / 1000}s")
            append("Velocidade: $playbackSpeed×")
        }

    private fun bitrateLabel(bps: Int): String =
        when {
            bps <= 0 -> "—"
            bps >= 1_000_000 -> "${bps / 100_000 / 10.0} Mbps"
            else -> "${bps / 1000} kbps"
        }

    /**
     * Formato do stream a partir da URL — SÓ a extensão/formato, nunca a URL
     * (que carrega as credenciais da lista). Ex.: ".mkv" → "MKV",
     * ".m3u8" → "HLS (m3u8)", ".ts" → "MPEG-TS".
     */
    fun streamFormatLabel(url: String?): String {
        if (url.isNullOrBlank()) return "desconhecido"
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "m3u8" -> "HLS (m3u8)"
            "mpd" -> "DASH (mpd)"
            "ts" -> "MPEG-TS (ts)"
            "ism", "isml", "ismv", "isma" -> "SmoothStreaming ($ext)"
            "mp4", "mkv", "avi", "mov", "webm", "flv", "mpg", "mpeg", "wmv", "m4v" -> ext.uppercase()
            else -> if (ext.isEmpty() || ext.length > 5) "desconhecido" else ext.uppercase()
        }
    }

    /**
     * Quem está decodificando, em linguagem clara: FFmpeg (software) ×
     * decoder do aparelho (hardware, c2./OMX.) × nome cru quando não dá
     * pra classificar. Null = decoder ainda não inicializou.
     */
    fun decoderLabel(decoderName: String?): String =
        when {
            decoderName.isNullOrBlank() -> "nenhum (não inicializou)"
            decoderName.contains("ffmpeg", ignoreCase = true) -> "FFmpeg (software) — $decoderName"
            decoderName.startsWith("c2.") || decoderName.startsWith("OMX.") ->
                "Hardware do aparelho — $decoderName"
            else -> decoderName
        }

    /** Monta o relatório completo que a tela "Relatório de erro" mostra. */
    fun formatReport(
        kind: String,
        timestamp: String,
        appVersion: String,
        device: String,
        screen: String,
        lastAction: String,
        detail: String,
    ): String =
        buildString {
            appendLine(REPORT_HEADER)
            appendLine("Tipo: $kind")
            appendLine("Quando: $timestamp")
            appendLine("App: $appVersion")
            appendLine("Aparelho: $device")
            appendLine("Tela: $screen")
            appendLine("Última ação: $lastAction")
            appendLine("----")
            append(detail.trim())
            appendLine()
        }

    /** Teto do título do conteúdo no relatório (nome de canal/filme, sem URL). */
    const val MAX_CONTENT_TITLE_CHARS: Int = 120

    /**
     * Título do conteúdo seguro pro relatório: sem URL (credencial nunca
     * entra), espaços normalizados, cortado em [MAX_CONTENT_TITLE_CHARS].
     */
    fun sanitizeContentTitle(title: String?): String? {
        val clean =
            title
                ?.replace(Regex("https?://\\S+"), "[endereço do servidor]")
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(MAX_CONTENT_TITLE_CHARS)
        return clean?.ifBlank { null }
    }

    /**
     * "canal ao vivo: X" / "filme: X" / "episódio: X" — o nome do conteúdo
     * no evento (v2.9: o congelamento chegava sem dizer QUAL canal travou).
     * Sem título, null (o evento omite a linha em vez de inventar).
     */
    fun contentLabel(
        kind: String?,
        title: String?,
    ): String? {
        val clean = sanitizeContentTitle(title) ?: return null
        val label =
            when (kind) {
                "live" -> "canal ao vivo"
                "movie" -> "filme"
                "episode" -> "episódio"
                "series" -> "série"
                "radio" -> "rádio"
                else -> "conteúdo"
            }
        return "$label: $clean"
    }

    /** Linha de evento do player pro relatório (erro, decoder, travamento). */
    @Suppress("LongParameterList") // os campos do evento são a especificação do relatório
    fun formatPlayerEvent(
        event: String,
        errorCodeName: String?,
        causeChain: String?,
        videoDecoder: String?,
        audioDecoder: String?,
        streamFormat: String,
        positionMs: Long,
        durationMs: Long,
        contentTitle: String? = null,
        contentKind: String? = null,
    ): String =
        buildString {
            appendLine("Evento: $event")
            contentLabel(contentKind, contentTitle)?.let { appendLine("Conteúdo: $it") }
            if (!errorCodeName.isNullOrBlank()) appendLine("Código: $errorCodeName")
            if (!causeChain.isNullOrBlank()) appendLine("Causa: $causeChain")
            appendLine("Decoder de vídeo: ${decoderLabel(videoDecoder)}")
            appendLine("Decoder de áudio: ${decoderLabel(audioDecoder)}")
            appendLine("Formato do stream: $streamFormat")
            appendLine("Posição: ${positionMs / 1000}s de ${durationMs / 1000}s")
        }.trim()
}
