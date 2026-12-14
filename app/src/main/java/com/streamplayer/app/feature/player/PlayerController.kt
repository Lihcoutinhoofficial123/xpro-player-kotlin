package com.streamplayer.app.feature.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.streamplayer.app.feature.diagnostics.CrashCapture
import com.streamplayer.app.integrations.BufferSize
import com.streamplayer.app.integrations.DecoderMode
import com.streamplayer.app.integrations.UserErrors
import com.streamplayer.core.Diagnostics
import com.streamplayer.core.PlaybackStallDetector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Estado observável do player pra UI (mini player, tela cheia, diagnóstico). */
data class PlayerState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val currentUrl: String? = null,
    // Mensagem limpa em pt-BR pra tela (nunca erro cru).
    val error: String? = null,
    // Código técnico pequeno embaixo da mensagem + no relatório (v2.2).
    val errorCode: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    // Decoder em uso de verdade (nome do MediaCodec/FFmpeg) — diagnóstico v2.2.
    val videoDecoder: String? = null,
    val audioDecoder: String? = null,
    // Sobe a cada reconstrução do motor (buffer/decoder) — a superfície reanexa o player novo.
    val generation: Int = 0,
    // Trilhas do conteúdo atual (pro menu Áudio e legendas do player).
    val tracks: Tracks? = null,
    // Fim do conteúdo (VOD) — a tela cheia usa pro próximo episódio automático.
    val ended: Boolean = false,
    // Controles v2.3: velocidade atual, atraso de áudio (sincronia) e se há
    // legenda externa aplicada. A UI lê daqui, sem tocar no motor.
    val playbackSpeed: Float = 1f,
    val audioDelayMs: Long = 0,
    val externalSubtitleName: String? = null,
    // Conteúdo atual (v2.9): o evento de congelamento/erro diz QUAL canal
    // ou filme travou — antes chegava sem nome nenhum.
    val title: String? = null,
    val kind: String? = null,
)

/** Ajustes de reprodução vindos das Configurações (buffer, decoder, idiomas, qualidade). */
data class PlaybackSettings(
    val bufferSize: BufferSize = BufferSize.MEDIO,
    val decoderMode: DecoderMode = DecoderMode.AUTO,
    val prefAudioLang: String = "",
    val prefSubLang: String = "",
    val videoQuality: com.streamplayer.app.integrations.VideoQuality =
        com.streamplayer.app.integrations.VideoQuality.AUTO,
)

/**
 * Controlador do player nativo (Media3/ExoPlayer) — O PLAYER QUE ENGOLA TUDO
 * (régua do Willian): HLS + DASH + SmoothStreaming, decoder FFmpeg da Jellyfin
 * (áudio E vídeo) e a garantia de áudio da [XProRenderersFactory]: AC3/EAC3/DTS
 * sempre decodificam; erro de decoder reconstrói em Software uma vez antes de
 * mostrar erro — nunca filme mudo sem tentar o outro caminho.
 *
 * v2.2 (diagnóstico): todo erro do player é registrado com código, causa,
 * decoder em uso e formato do stream; vigia de reprodução congelada (posição
 * parada/sem primeiro frame) tenta a recuperação e grava o evento.
 */
@Suppress("LargeClass", "TooManyFunctions") // motor único do player: dividir espalharia o estado
class PlayerController(
    context: Context,
    initialSettings: PlaybackSettings = PlaybackSettings(),
    // Estado compartilhado do holder: a UI observa sem precisar criar o motor.
    stateFlow: MutableStateFlow<PlayerState> = MutableStateFlow(PlayerState()),
) {
    private companion object {
        // Tabela de buffers (ms): mínimo, máximo, pra começar, após travar.
        const val S_MIN_MS: Int = 2_500
        const val S_MAX_MS: Int = 10_000
        const val S_PLAY_MS: Int = 500
        const val S_REBUFFER_MS: Int = 1_000
        const val M_MIN_MS: Int = 5_000
        const val M_MAX_MS: Int = 20_000
        const val M_PLAY_MS: Int = 1_000
        const val M_REBUFFER_MS: Int = 2_000
        const val L_MIN_MS: Int = 15_000
        const val L_MAX_MS: Int = 50_000
        const val L_PLAY_MS: Int = 2_500
        const val L_REBUFFER_MS: Int = 5_000
        const val WATCHDOG_TICK_MS: Long = 1_000
        const val MAX_CAUSE_DEPTH: Int = 5
        const val MIN_SPEED: Float = 0.5f
        const val MAX_SPEED: Float = 2f
        const val MAX_MESSAGE_CHARS: Int = 300

        // Borda ao vivo com folga (v2.9): 14s atrás da borda absorve
        // segmento grande/rede oscilando sem cair fora da janela; a
        // correção suave de velocidade (0,95–1,05) mantém o atraso.
        const val LIVE_TARGET_OFFSET_MS: Long = 14_000
        const val LIVE_MIN_SPEED: Float = 0.95f
        const val LIVE_MAX_SPEED: Float = 1.05f

        // Teto de trilha da reconstrução Hardware (4K que congela → 1080p).
        const val RECOVERY_MAX_VIDEO_WIDTH: Int = 1920
        const val RECOVERY_MAX_VIDEO_HEIGHT: Int = 1080
    }

    private val appContext = context.applicationContext
    private val _state: MutableStateFlow<PlayerState> = stateFlow

    // Sincronia de áudio: um processador só, atravessa as reconstruções.
    // DECLARADO ANTES do player: buildPlayer() roda na inicialização e o
    // usa — depois dele, o campo ainda é null (NPE provado pelo soak AVD).
    private val audioDelayProcessor = AudioDelayProcessor()

    var player: ExoPlayer = buildPlayer(initialSettings)
        private set

    private var trackSelector: DefaultTrackSelector = DefaultTrackSelector(appContext)

    // Ajustes que o usuário pediu (Configurações) × ajustes do motor atual.
    // Na recuperação automática o motor vai pra Software sem mudar a config;
    // no próximo conteúdo, volta pros ajustes do usuário.
    private var applied = initialSettings
    private var engineSettings = initialSettings
    private var recoveryOverride: Boolean = false
    private var recoveryTried: Boolean = false

    // Estágios da recuperação já tentados neste conteúdo (v2.9, política
    // pura em Diagnostics.nextRecoveryAction): borda ao vivo, recargas
    // (teto Diagnostics.MAX_RECOVERY_RELOADS) e reconstrução Hardware.
    private var seekEdgeTried: Boolean = false
    private var recoveryReloads: Int = 0
    private var hardwareRebuildTried: Boolean = false

    // Teto de trilha da reconstrução Hardware (0 = sem teto de recuperação).
    private var recoveryMaxVideoWidth: Int = 0
    private var recoveryMaxVideoHeight: Int = 0

    // O conteúdo atual é ao vivo? (quem carrega diz; isCurrentMediaItemLive
    // do motor confirma, mas some depois do release — guardar aqui.)
    private var currentIsLive: Boolean = false

    // Legenda externa aplicada ao item atual (null = nenhuma).
    private var externalSubtitle: MediaItem.SubtitleConfiguration? = null
    private var externalSubtitleName: String? = null

    /** Avisado antes/depois de reconstruir o motor (o holder solta e reanexa a superfície dona). */
    var onEngineRebuilding: (() -> Unit)? = null
    var onEngineRebuilt: (() -> Unit)? = null

    val state: StateFlow<PlayerState> = _state

    private var listener: Player.Listener? = null
    private var analyticsAttachedTo: ExoPlayer? = null

    // Vigia de reprodução congelada: máquina de estados pura do :core
    // (detector por delta — a virada da janela HLS não acusa mais).
    private val mainHandler = Handler(Looper.getMainLooper())
    private var watchdogRunning: Boolean = false
    private val stallDetector = PlaybackStallDetector { SystemClock.elapsedRealtime() }
    private var firstFrameRendered: Boolean = false

    // O conteúdo tem trilha de vídeo? null = trilhas ainda não conhecidas.
    // Rádio (só áudio) nunca renderiza frame — não é "sem primeiro frame".
    private var hasVideoTrack: Boolean? = null

    private fun loadControlFor(size: BufferSize): DefaultLoadControl =
        when (size) {
            // (buffer mínimo, buffer máximo, mínimo pra COMEÇAR, mínimo pra retomar após travar)
            // Meta do Willian: canal ao vivo com primeiro frame em até ~4s em
            // internet boa — começar exige pouco buffer (1s no Médio).
            BufferSize.PEQUENO -> DefaultLoadControl.Builder().setBufferDurationsMs(S_MIN_MS, S_MAX_MS, S_PLAY_MS, S_REBUFFER_MS).build()
            BufferSize.MEDIO -> DefaultLoadControl.Builder().setBufferDurationsMs(M_MIN_MS, M_MAX_MS, M_PLAY_MS, M_REBUFFER_MS).build()
            BufferSize.GRANDE -> DefaultLoadControl.Builder().setBufferDurationsMs(L_MIN_MS, L_MAX_MS, L_PLAY_MS, L_REBUFFER_MS).build()
        }

    private fun buildPlayer(settings: PlaybackSettings): ExoPlayer {
        val renderersFactory = XProRenderersFactory(appContext, settings.decoderMode, audioDelayProcessor)
        val httpFactory =
            DefaultHttpDataSource
                .Factory()
                .setUserAgent("XProPlayer/1.0 (Android)")
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(20_000)
        val dataSourceFactory = DefaultDataSource.Factory(appContext, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        trackSelector = DefaultTrackSelector(appContext)
        applyPreferredLanguages(settings)
        return ExoPlayer
            .Builder(appContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControlFor(settings.bufferSize))
            .setTrackSelector(trackSelector)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    /** Idiomas preferidos + teto de qualidade: entram na hora, sem reconstruir o motor. */
    private fun applyPreferredLanguages(settings: PlaybackSettings) {
        val builder = trackSelector.buildUponParameters()
        if (settings.prefAudioLang.isNotEmpty()) builder.setPreferredAudioLanguage(settings.prefAudioLang)
        when {
            settings.prefSubLang == "off" -> builder.setPreferredTextLanguage(null).setSelectUndeterminedTextLanguage(false)
            settings.prefSubLang.isNotEmpty() -> builder.setPreferredTextLanguage(settings.prefSubLang)
        }
        // Teto efetivo = menor entre a qualidade das Configurações e o teto
        // de recuperação (reconstrução Hardware de um 4K que congelou).
        val caps =
            listOf(
                settings.videoQuality.maxWidth to settings.videoQuality.maxHeight,
                recoveryMaxVideoWidth to recoveryMaxVideoHeight,
            ).filter { it.first > 0 && it.second > 0 }
        if (caps.isEmpty()) {
            builder.setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
        } else {
            builder.setMaxVideoSize(caps.minOf { it.first }, caps.minOf { it.second })
        }
        trackSelector.setParameters(builder)
    }

    /**
     * Aplica os ajustes das Configurações. Idiomas entram na hora;
     * buffer/decoder reconstróem o motor SEM perder conteúdo nem posição.
     * Durante uma recuperação automática, a estrutura fica em Software até o
     * próximo conteúdo (a config do usuário não muda).
     */
    fun applySettings(settings: PlaybackSettings) {
        applied = settings
        if (recoveryOverride) {
            applyPreferredLanguages(settings)
            return
        }
        val structureChanged =
            settings.bufferSize != engineSettings.bufferSize || settings.decoderMode != engineSettings.decoderMode
        if (!structureChanged) {
            applyPreferredLanguages(settings)
            return
        }
        rebuild(settings)
    }

    /** Reconstrói o motor preservando item, posição e play/pause. */
    private fun rebuild(settings: PlaybackSettings) {
        val old = player
        val item = old.currentMediaItem
        val pos = old.currentPosition.coerceAtLeast(0)
        val wasPlaying = old.playWhenReady
        // ANTES do release (v2.9): depois de liberar, isCurrentMediaItemLive
        // do motor velho não responde mais — e live retomava na posição
        // velha, fora da janela.
        val wasLive = currentIsLive || old.isCurrentMediaItemLive
        // Solta a superfície dona ANTES de liberar o motor velho (a dona é a
        // mesma; ela reanexa o motor novo logo depois).
        onEngineRebuilding?.invoke()
        listener?.let { old.removeListener(it) }
        listener = null
        analyticsAttachedTo = null
        old.release()
        engineSettings = settings
        player = buildPlayer(settings)
        attach()
        // v2.3: motor novo = primeiro frame novo. Sem reiniciar a marca, a
        // recuperação que nascia SEM vídeo passava despercebida pelo vigia
        // (firstFrameRendered continuava true do motor velho).
        firstFrameRendered = false
        hasVideoTrack = null
        if (item != null) {
            player.setMediaItem(item)
            // Ao vivo (v2.8): a janela HLS desliza — voltar pra posição
            // velha (ex.: 35s de 50s) caía fora da janela e congelava de
            // novo. Live retoma na borda ao vivo; VOD retoma na posição.
            if (wasLive) {
                player.seekToDefaultPosition()
            } else if (pos > 0) {
                player.seekTo(pos)
            }
            player.prepare()
            player.playWhenReady = wasPlaying
            player.setPlaybackSpeed(_state.value.playbackSpeed)
        }
        _state.value =
            _state.value.copy(
                generation = _state.value.generation + 1,
                videoDecoder = null,
                audioDecoder = null,
            )
        resetStallBaseline()
        onEngineRebuilt?.invoke()
    }

    /**
     * Recuperação automática em ESTÁGIOS (v2.9, política pura em
     * [Diagnostics.nextRecoveryAction]):
     * - AO VIVO: borda no mesmo motor → recarregar na borda → reconstruir
     *   Hardware com teto de trilha → Software só com erro de decoder e por
     *   último. (A v2.3 reconstruía em Software de cara: num 4K o FFmpeg
     *   não sustenta e o congelamento virava real.)
     * - VOD com erro de decoder: Software primeiro, depois recargas.
     * - Esgotou: avisa NA TELA com "Tentar de novo" (antes o GIVE_UP só
     *   registrava e a imagem ficava congelada sem explicação).
     * Devolve true se tratou (inclusive desistindo com aviso).
     */
    private fun recover(
        reason: String,
        decoderError: Boolean = false,
    ): Boolean =
        when (
            Diagnostics.nextRecoveryAction(
                Diagnostics.RecoveryContext(
                    isLive = currentIsLive || player.isCurrentMediaItemLive,
                    decoderError = decoderError,
                    seekEdgeTried = seekEdgeTried,
                    reloadAttempts = recoveryReloads,
                    hardwareRebuildTried = hardwareRebuildTried,
                    softwareTried = recoveryTried,
                    alreadySoftware = engineSettings.decoderMode == DecoderMode.SOFTWARE,
                ),
            )
        ) {
            Diagnostics.RecoveryAction.SEEK_TO_EDGE -> seekToLiveEdge(reason)
            Diagnostics.RecoveryAction.RELOAD_ITEM -> reloadCurrentItem(reason)
            Diagnostics.RecoveryAction.REBUILD_HARDWARE -> rebuildHardware(reason)
            Diagnostics.RecoveryAction.SOFTWARE_REBUILD -> recoverWithSoftware(reason)
            Diagnostics.RecoveryAction.GIVE_UP -> giveUp(reason)
        }

    /** 1º estágio ao vivo: pula pra borda no MESMO motor, sem reconstruir nada. */
    private fun seekToLiveEdge(reason: String): Boolean {
        seekEdgeTried = true
        recordRecoveryEvent("$reason — pulando pra borda ao vivo no mesmo motor")
        firstFrameRendered = false
        _state.value = _state.value.copy(error = null, errorCode = null, isBuffering = true)
        player.seekToDefaultPosition()
        player.playWhenReady = true
        resetStallBaseline()
        return true
    }

    /**
     * Reconstrói em Hardware com teto de trilha 1080p: canal 4K que o
     * aparelho não sustenta volta em 1080p em vez de congelar — e nunca em
     * Software, que em 4K é pior ainda. O próximo conteúdo volta pros
     * ajustes do usuário (recoveryOverride).
     */
    private fun rebuildHardware(reason: String): Boolean {
        hardwareRebuildTried = true
        recoveryOverride = true
        recoveryMaxVideoWidth = RECOVERY_MAX_VIDEO_WIDTH
        recoveryMaxVideoHeight = RECOVERY_MAX_VIDEO_HEIGHT
        recordRecoveryEvent("$reason — reconstruindo o motor em Hardware com teto de trilha 1080p")
        _state.value = _state.value.copy(error = null, errorCode = null, isBuffering = true)
        val decoder = if (applied.decoderMode == DecoderMode.SOFTWARE) DecoderMode.AUTO else applied.decoderMode
        rebuild(applied.copy(decoderMode = decoder))
        return true
    }

    private fun recoverWithSoftware(reason: String): Boolean {
        recoveryTried = true
        recoveryOverride = true
        recordRecoveryEvent("$reason — reconstruindo o motor em Software (FFmpeg) e tentando de novo")
        _state.value = _state.value.copy(error = null, errorCode = null, isBuffering = true)
        rebuild(applied.copy(decoderMode = DecoderMode.SOFTWARE))
        return true
    }

    /**
     * Recarrega o item atual (ao vivo, na borda; VOD, na posição) —
     * reconexão de verdade. [countAttempt] false no "Tentar de novo" manual,
     * que zera os contadores antes.
     */
    private fun reloadCurrentItem(
        reason: String,
        countAttempt: Boolean = true,
    ): Boolean {
        val item = player.currentMediaItem ?: return false
        if (countAttempt) recoveryReloads++
        recordRecoveryEvent(
            "$reason — recarregando o conteúdo" +
                if (countAttempt) " (tentativa $recoveryReloads de ${Diagnostics.MAX_RECOVERY_RELOADS})" else "",
        )
        val pos = currentPosition()
        val wasPlaying = player.playWhenReady
        val wasLive = currentIsLive || player.isCurrentMediaItemLive
        firstFrameRendered = false
        hasVideoTrack = null
        _state.value = _state.value.copy(error = null, errorCode = null, isBuffering = true)
        player.setMediaItem(item)
        if (wasLive) {
            player.seekToDefaultPosition()
        } else if (pos > 0) {
            player.seekTo(pos)
        }
        player.prepare()
        player.playWhenReady = wasPlaying
        resetStallBaseline()
        return true
    }

    /**
     * Esgotou a recuperação: registra E avisa na tela (v2.9). O botão
     * "Tentar de novo" ([retry]) zera os contadores e recarrega.
     */
    private fun giveUp(reason: String): Boolean {
        CrashCapture.recordEvent(
            kind = "Reprodução congelada",
            detail = playerEventDetail(event = "$reason — recuperação automática esgotada"),
            promoteToReport = true,
        )
        _state.value =
            _state.value.copy(
                isBuffering = false,
                error = "A reprodução travou e não consegui recuperar sozinho. Toque em Tentar de novo.",
                errorCode = "RECUPERACAO_ESGOTADA",
            )
        return true
    }

    /** Zera os contadores de recuperação (conteúdo novo / tentar de novo). */
    private fun resetRecoveryCounters() {
        recoveryTried = false
        seekEdgeTried = false
        recoveryReloads = 0
        hardwareRebuildTried = false
        recoveryMaxVideoWidth = 0
        recoveryMaxVideoHeight = 0
    }

    /** Detalhe de evento do player com o nome do conteúdo (sem URL). */
    private fun playerEventDetail(
        event: String,
        errorCodeName: String? = _state.value.errorCode,
        causeChain: String? = null,
    ): String =
        Diagnostics.formatPlayerEvent(
            event = event,
            errorCodeName = errorCodeName,
            causeChain = causeChain,
            videoDecoder = _state.value.videoDecoder,
            audioDecoder = _state.value.audioDecoder,
            streamFormat = Diagnostics.streamFormatLabel(_state.value.currentUrl),
            positionMs = currentPosition(),
            durationMs = duration(),
            contentTitle = _state.value.title,
            contentKind = _state.value.kind,
        )

    private fun recordRecoveryEvent(event: String) {
        CrashCapture.recordEvent(
            kind = "Recuperação automática do player",
            detail = playerEventDetail(event = event),
            promoteToReport = false,
        )
    }

    fun attach() {
        if (listener == null) {
            val l =
                object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) = sync()

                    override fun onPlaybackStateChanged(playbackState: Int) = sync()

                    override fun onTracksChanged(tracks: Tracks) {
                        hasVideoTrack = tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
                        _state.value = _state.value.copy(tracks = tracks)
                    }

                    override fun onPlayerError(error: PlaybackException) = handlePlayerError(error)

                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = sync()
                }
            listener = l
            player.addListener(l)
        }
        if (analyticsAttachedTo !== player) {
            analyticsAttachedTo = player
            player.addAnalyticsListener(analyticsListener)
        }
        startWatchdog()
        sync()
    }

    /** Decoder em uso + primeiro frame + erro de codec: a prova do diagnóstico. */
    private val analyticsListener =
        object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                _state.value = _state.value.copy(videoDecoder = decoderName)
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                _state.value = _state.value.copy(audioDecoder = decoderName)
            }

            override fun onRenderedFirstFrame(
                eventTime: AnalyticsListener.EventTime,
                output: Any,
                renderTimeMs: Long,
            ) {
                firstFrameRendered = true
                stallDetector.noteFirstFrame(currentPosition())
            }

            override fun onVideoCodecError(
                eventTime: AnalyticsListener.EventTime,
                videoCodecError: Exception,
            ) {
                recordCodecError("Erro de codec de vídeo", videoCodecError)
            }

            override fun onAudioCodecError(
                eventTime: AnalyticsListener.EventTime,
                audioCodecError: Exception,
            ) {
                recordCodecError("Erro de codec de áudio", audioCodecError)
            }
        }

    private fun recordCodecError(
        kind: String,
        error: Exception,
    ) {
        CrashCapture.recordEvent(
            kind = kind,
            detail =
                playerEventDetail(
                    event = kind,
                    errorCodeName = error.javaClass.simpleName,
                    causeChain = sanitize(error.message),
                ),
            promoteToReport = false,
        )
    }

    private fun handlePlayerError(error: PlaybackException) {
        // HTTP com status (403/404…) no código: diagnóstico sem adivinhar.
        val httpStatus =
            generateSequence(error as Throwable) { it.cause }
                .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()
                ?.responseCode
        val codeName =
            if (httpStatus != null) "${error.errorCodeName} (HTTP $httpStatus)" else error.errorCodeName
        val decoderFailure =
            codeName.contains("DECODER", ignoreCase = true) ||
                codeName.contains("AUDIO_TRACK", ignoreCase = true) ||
                codeName.contains("CODEC", ignoreCase = true)
        // Erro de decoder: tenta os estágios de recuperação antes de desistir.
        if (decoderFailure && recover("erro de decoder ($codeName)", decoderError = true)) return
        val detail =
            playerEventDetail(
                event = "erro do player sem recuperação",
                errorCodeName = codeName,
                causeChain = causeChainOf(error),
            )
        CrashCapture.recordEvent(kind = "Erro do player", detail = detail, promoteToReport = true)
        _state.value =
            _state.value.copy(
                isBuffering = false,
                error = UserErrors.playback(codeName),
                errorCode = codeName,
            )
    }

    /** Cadeia de causas sem URL (mensagem de erro de rede pode carregar a URL com credenciais). */
    private fun causeChainOf(error: Throwable): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            val message = sanitize(current.message)
            parts += if (message.isNullOrBlank()) current.javaClass.simpleName else "${current.javaClass.simpleName}: $message"
            current = current.cause
            depth++
        }
        return parts.joinToString(" ← ")
    }

    private fun sanitize(text: String?): String? = text?.replace(Regex("https?://\\S+"), "[endereço do servidor]")?.take(MAX_MESSAGE_CHARS)

    // ---------- Vigia de reprodução congelada ----------

    private fun resetStallBaseline() {
        stallDetector.reset(currentPosition())
    }

    /**
     * Troca de activity (entrar/sair da tela cheia) ou anexo de superfície:
     * carência pro vigia não acusar enquanto a saída de vídeo troca de dona.
     */
    fun noteSurfaceTransition() {
        stallDetector.noteSurfaceTransition()
    }

    private fun startWatchdog() {
        if (watchdogRunning) return
        watchdogRunning = true
        mainHandler.postDelayed(watchdogTick, WATCHDOG_TICK_MS)
    }

    private val watchdogTick =
        object : Runnable {
            override fun run() {
                if (!watchdogRunning) return
                runCatching { checkPlaybackStall() }
                mainHandler.postDelayed(this, WATCHDOG_TICK_MS)
            }
        }

    private fun checkPlaybackStall() {
        // Detector por delta do :core (v2.9): a virada da janela deslizante
        // do HLS (posição pula pra trás) rebaseia e NÃO acusa; segundo
        // plano de verdade e carência pós-troca de tela também não. A tela
        // cheia é activity própria com foreground próprio — antes a
        // MainActivity pausada marcava "segundo plano" durante toda ela.
        val kind =
            stallDetector.tick(
                positionMs = currentPosition(),
                playWhenReady = player.playWhenReady,
                ready = player.playbackState == Player.STATE_READY,
                buffering = player.playbackState == Player.STATE_BUFFERING,
                foreground = CrashCapture.foreground,
                firstFrameRendered = firstFrameRendered,
                hasVideoTrack = hasVideoTrack,
            ) ?: return
        val reason =
            when (kind) {
                PlaybackStallDetector.StallKind.NO_FIRST_FRAME -> "sem primeiro frame"
                PlaybackStallDetector.StallKind.BUFFERING -> "carregando sem andar (buffering)"
                PlaybackStallDetector.StallKind.FROZEN -> "imagem/posição congelada"
            }
        recover(reason)
    }

    private fun sync() {
        _state.value =
            _state.value.copy(
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = player.duration.coerceAtLeast(0),
                videoWidth = player.videoSize.width,
                videoHeight = player.videoSize.height,
                ended = player.playbackState == Player.STATE_ENDED,
            )
    }

    /** Troca a trilha (áudio ou legenda) pelo menu do player; group=null limpa a escolha (automático). */
    fun selectTrack(
        group: Tracks.Group?,
        trackIndex: Int,
    ) {
        if (group == null) {
            trackSelector.setParameters(trackSelector.buildUponParameters().clearOverrides())
            return
        }
        trackSelector.setParameters(
            trackSelector
                .buildUponParameters()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex)),
        )
    }

    fun disableTextTracks() {
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true)
                .build()
    }

    fun enableTextTracks() {
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false)
                .build()
    }

    /** Carrega uma URL (stream ou arquivo local de download) e toca. */
    fun load(
        url: String,
        startPositionMs: Long = 0,
        autoplay: Boolean = true,
        isLive: Boolean = false,
        title: String? = null,
        kind: String? = null,
    ) {
        // Recuperação vale só pro conteúdo que falhou: o próximo volta pros
        // ajustes do usuário (reconstrói se o motor ficou em Software ou
        // com teto de trilha; o teto cai antes, pra reconstrução nascer livre).
        resetRecoveryCounters()
        currentIsLive = isLive
        if (recoveryOverride) {
            recoveryOverride = false
            if (applied.bufferSize != engineSettings.bufferSize || applied.decoderMode != engineSettings.decoderMode) {
                rebuild(applied)
            }
        }
        // Levanta o teto de trilha de recuperação mesmo sem reconstruir.
        applyPreferredLanguages(applied)
        firstFrameRendered = false
        hasVideoTrack = null
        externalSubtitle = null
        externalSubtitleName = null
        _state.value =
            PlayerState(
                isBuffering = true,
                currentUrl = url,
                generation = _state.value.generation,
                // Velocidade e sincronia são do usuário, não do conteúdo:
                // atravessam a troca de canal/filme.
                playbackSpeed = _state.value.playbackSpeed,
                audioDelayMs = _state.value.audioDelayMs,
                title = title,
                kind = kind,
            )
        resetStallBaseline()
        val mediaItem =
            if (isLive) {
                // Ao vivo perto da borda com correção suave de velocidade:
                // não fica pra trás acumulando atraso até congelar.
                MediaItem
                    .Builder()
                    .setUri(url)
                    .setLiveConfiguration(
                        MediaItem.LiveConfiguration
                            .Builder()
                            .setTargetOffsetMs(LIVE_TARGET_OFFSET_MS)
                            .setMinPlaybackSpeed(LIVE_MIN_SPEED)
                            .setMaxPlaybackSpeed(LIVE_MAX_SPEED)
                            .build(),
                    ).build()
            } else {
                MediaItem.fromUri(url)
            }
        player.setMediaItem(mediaItem)
        if (startPositionMs > 0 && !isLive) player.seekTo(startPositionMs)
        player.prepare()
        player.playWhenReady = autoplay
        player.setPlaybackSpeed(_state.value.playbackSpeed)
    }

    /**
     * Recarregar/reconectar manual (botão da tela cheia): zera os
     * contadores da recuperação e recarrega — ao vivo, NA BORDA (v2.9:
     * antes buscava a posição velha, fora da janela deslizante, e
     * congelava de novo). Se o motor ficou em Software/teto pela
     * recuperação, volta pros ajustes do usuário antes.
     */
    fun reload() {
        if (player.currentMediaItem == null) return
        resetRecoveryCounters()
        if (recoveryOverride) {
            recoveryOverride = false
            if (applied.bufferSize != engineSettings.bufferSize || applied.decoderMode != engineSettings.decoderMode) {
                _state.value = _state.value.copy(error = null, errorCode = null, isBuffering = true)
                rebuild(applied)
                return
            }
            applyPreferredLanguages(applied)
        }
        reloadCurrentItem("recarregar manual", countAttempt = false)
    }

    /** "Tentar de novo" do aviso de recuperação esgotada: mesmo caminho do recarregar manual. */
    fun retry() {
        CrashCapture.trace("Player", "tentar de novo após recuperação esgotada")
        reload()
    }

    /** Velocidade de reprodução (0,5×–2×), aplicada na hora. */
    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        player.setPlaybackSpeed(clamped)
        _state.value = _state.value.copy(playbackSpeed = clamped)
    }

    /**
     * Sincronia de áudio: atrasa o som em [delayMs] (0–2000ms) de verdade,
     * via [AudioDelayProcessor] na cadeia PCM do sink. O seek curto na
     * posição atual força o flush que recoloca o atraso desde já.
     */
    fun setAudioDelayMs(delayMs: Long) {
        val clamped = delayMs.coerceIn(0, AudioDelayProcessor.MAX_DELAY_MS)
        audioDelayProcessor.delayMs = clamped
        _state.value = _state.value.copy(audioDelayMs = clamped)
        if (player.currentMediaItem != null) {
            if (currentIsLive || player.isCurrentMediaItemLive) {
                player.seekToDefaultPosition()
            } else {
                player.seekTo(currentPosition())
            }
            resetStallBaseline()
        }
    }

    /**
     * Legenda externa (.srt/.vtt escolhida pelo usuário via SAF): reconstrói
     * o item com a legenda como trilha de texto, preservando posição e
     * play/pause. [uri] precisa de permissão de leitura concedida (o SAF
     * entrega; a tela cheia pede persistente).
     */
    fun applyExternalSubtitle(
        uri: Uri,
        displayName: String,
    ) {
        val mime =
            when {
                displayName.endsWith(".vtt", ignoreCase = true) -> MimeTypes.TEXT_VTT
                else -> MimeTypes.APPLICATION_SUBRIP
            }
        val config =
            MediaItem.SubtitleConfiguration
                .Builder(uri)
                .setMimeType(mime)
                .setLanguage("pt")
                .setLabel(displayName)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        externalSubtitle = config
        externalSubtitleName = displayName
        rebuildItemWithSubtitle()
    }

    /** Remove a legenda externa, preservando posição e play/pause. */
    fun clearExternalSubtitle() {
        if (externalSubtitle == null) return
        externalSubtitle = null
        externalSubtitleName = null
        rebuildItemWithSubtitle()
    }

    private fun rebuildItemWithSubtitle() {
        val current = player.currentMediaItem ?: return
        val pos = currentPosition()
        val wasPlaying = player.playWhenReady
        val rebuilt =
            current
                .buildUpon()
                .setSubtitleConfigurations(listOfNotNull(externalSubtitle))
                .build()
        firstFrameRendered = false
        hasVideoTrack = null
        _state.value =
            _state.value.copy(
                isBuffering = true,
                externalSubtitleName = externalSubtitleName,
            )
        enableTextTracks()
        player.setMediaItem(rebuilt)
        // Ao vivo retoma na borda (v2.9): a posição velha já saiu da janela.
        if (currentIsLive || player.isCurrentMediaItemLive) {
            player.seekToDefaultPosition()
        } else if (pos > 0) {
            player.seekTo(pos)
        }
        player.prepare()
        player.playWhenReady = wasPlaying
        resetStallBaseline()
    }

    /**
     * Stats do player em texto (decoder, resolução, bitrate, buffer,
     * formato) — sem URL, igual ao relatório de erro.
     */
    fun statsText(): String {
        val videoFormat =
            player.currentTracks.groups
                .firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                ?.let { group ->
                    (0 until group.length)
                        .firstOrNull { group.isTrackSelected(it) }
                        ?.let { group.getTrackFormat(it) }
                }
        val audioFormat =
            player.currentTracks.groups
                .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                ?.let { group ->
                    (0 until group.length)
                        .firstOrNull { group.isTrackSelected(it) }
                        ?.let { group.getTrackFormat(it) }
                }
        val bufferedMs = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0)
        return Diagnostics.formatPlayerStats(
            videoDecoder = _state.value.videoDecoder,
            audioDecoder = _state.value.audioDecoder,
            videoWidth = _state.value.videoWidth,
            videoHeight = _state.value.videoHeight,
            videoBitrateBps = videoFormat?.bitrate ?: 0,
            audioBitrateBps = audioFormat?.bitrate ?: 0,
            bufferedMs = bufferedMs,
            streamFormat = Diagnostics.streamFormatLabel(_state.value.currentUrl),
            playbackSpeed = _state.value.playbackSpeed,
        )
    }

    fun play() {
        player.play()
    }

    fun pause() {
        player.pause()
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
        resetStallBaseline()
    }

    fun seekBy(deltaMs: Long) {
        seekTo((player.currentPosition + deltaMs).coerceAtLeast(0))
    }

    fun stop() {
        currentIsLive = false
        player.stop()
        externalSubtitle = null
        externalSubtitleName = null
        _state.value =
            PlayerState(
                generation = _state.value.generation,
                playbackSpeed = _state.value.playbackSpeed,
                audioDelayMs = _state.value.audioDelayMs,
            )
        resetStallBaseline()
    }

    fun currentPosition(): Long = player.currentPosition.coerceAtLeast(0)

    fun duration(): Long = player.duration.coerceAtLeast(0)

    fun release() {
        watchdogRunning = false
        mainHandler.removeCallbacks(watchdogTick)
        listener?.let { player.removeListener(it) }
        listener = null
        analyticsAttachedTo = null
        player.release()
    }
}
