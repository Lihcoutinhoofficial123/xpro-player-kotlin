package com.streamplayer.app.feature.player

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.designsystem.tvFocusHighlight
import com.streamplayer.app.feature.diagnostics.CrashCapture
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * CHROMECAST DE VERDADE (v2.3) — sessão Cast oficial com o RECEIVER PADRÃO
 * do Google (CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID):
 * não precisa de conta, registro nem app id próprio. O celular vira o
 * controle: play/pause, seek, parar e volume na barra do Cast.
 *
 * Fluxo: botão Transmitir → [CastDeviceDialog] lista as TVs encontradas
 * (MediaRouter) → tocar numa inicia a sessão → a mídia atual (URL, título,
 * capa, posição) vai pra TV e o player LOCAL pausa → desconectar devolve a
 * reprodução pro aparelho na posição onde a TV parou.
 *
 * Sem Google Play services / sem TV na rede: a lista vem vazia e a tela
 * oferece o espelhamento do sistema (ExternalActions.openCastSettings) —
 * nenhum botão morto.
 *
 * Julgado primeiro na TV: alvos grandes, texto legível de longe, foco de
 * controle remoto nos botões (clickable do Compose é focável por D-pad).
 *
 * Abaixo, as opções do Cast lidas pelo framework via meta-data do Manifest.
 */
class XProCastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions
            .Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** Estado da transmissão pra UI (barra de controle do Cast). */
data class CastState(
    val connected: Boolean = false,
    val deviceName: String? = null,
    val title: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Float = 0.5f,
)

object CastController {
    private val _state = MutableStateFlow(CastState())
    val state: StateFlow<CastState> = _state

    private var sessionListenerRegistered: Boolean = false
    private var remoteCallback: RemoteMediaClient.Callback? = null

    // Posição/título do que foi mandado pra TV (pra retomar local ao sair).
    private var castTitle: String? = null

    private fun castContext(context: Context): CastContext? = runCatching { CastContext.getSharedInstance(context.applicationContext) }.getOrNull()

    /** Há Cast neste aparelho? (Play services presente e framework de pé.) */
    fun isAvailable(context: Context): Boolean = castContext(context) != null

    private fun session(context: Context): CastSession? = castContext(context)?.sessionManager?.currentCastSession

    private fun remoteClient(context: Context): RemoteMediaClient? = session(context)?.remoteMediaClient

    /**
     * TVs/Chromecasts encontrados na rede agora. A descoberta do MediaRouter
     * é ligada enquanto o diálogo está aberto ([startDiscovery]).
     */
    fun devices(context: Context): List<MediaRouter.RouteInfo> {
        val router = MediaRouter.getInstance(context.applicationContext)
        val selector = castSelector()
        return router.routes.filter { route ->
            route.matchesSelector(selector) && !route.isDefault && route.isEnabled
        }
    }

    private fun castSelector(): MediaRouteSelector =
        MediaRouteSelector
            .Builder()
            .addControlCategory(
                CastMediaControlIntent.categoryForCast(
                    CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID,
                ),
            ).build()

    /** Liga a busca de TVs (chamar com o diálogo aberto; desligar ao fechar). */
    fun startDiscovery(context: Context) {
        ensureSessionListener(context)
        runCatching {
            MediaRouter
                .getInstance(context.applicationContext)
                .addCallback(castSelector(), discoveryCallback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        }
    }

    fun stopDiscovery(context: Context) {
        runCatching {
            MediaRouter.getInstance(context.applicationContext).removeCallback(discoveryCallback)
        }
    }

    private val discoveryCallback =
        object : MediaRouter.Callback() {
            // A lista é relida pela UI a cada segundo com o diálogo aberto;
            // o callback só mantém a descoberta ativa.
            override fun onRouteAdded(
                router: MediaRouter,
                route: MediaRouter.RouteInfo,
            ) = Unit

            override fun onRouteRemoved(
                router: MediaRouter,
                route: MediaRouter.RouteInfo,
            ) = Unit
        }

    /**
     * Conecta na TV escolhida e manda a mídia atual. O local pausa assim que
     * a sessão sobe (listener), e retoma ao desconectar.
     */
    fun connectAndPlay(
        context: Context,
        route: MediaRouter.RouteInfo,
        url: String,
        title: String,
        imageUrl: String?,
        positionMs: Long,
        isLive: Boolean,
    ) {
        ensureSessionListener(context)
        castTitle = title
        pendingLoad = PendingLoad(url, title, imageUrl, positionMs, isLive)
        CrashCapture.action("transmitir pra TV (Chromecast)")
        runCatching {
            MediaRouter.getInstance(context.applicationContext).selectRoute(route)
        }.onFailure {
            pendingLoad = null
            CrashCapture.recordEvent(
                kind = "Chromecast",
                detail = "Falha ao selecionar a TV: ${it.javaClass.simpleName}",
                promoteToReport = false,
            )
        }
    }

    private data class PendingLoad(
        val url: String,
        val title: String,
        val imageUrl: String?,
        val positionMs: Long,
        val isLive: Boolean,
    )

    @Volatile
    private var pendingLoad: PendingLoad? = null

    private fun loadPending(context: Context) {
        val pending = pendingLoad ?: return
        val client = remoteClient(context) ?: return
        pendingLoad = null
        val metadata =
            MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
                putString(MediaMetadata.KEY_TITLE, pending.title)
                pending.imageUrl?.let { addImage(WebImage(Uri.parse(it))) }
            }
        val mediaInfo =
            MediaInfo
                .Builder(pending.url)
                .setStreamType(if (pending.isLive) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(contentTypeFor(pending.url))
                .setMetadata(metadata)
                .build()
        val request =
            MediaLoadRequestData
                .Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .setCurrentTime(pending.positionMs.coerceAtLeast(0))
                .build()
        runCatching { client.load(request) }
        // O local pausa: quem toca agora é a TV.
        PlayerHolder.peek()?.pause()
        refreshState(context)
    }

    private fun contentTypeFor(url: String): String {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".m3u8") -> "application/x-mpegURL"
            path.endsWith(".mpd") -> "application/dash+xml"
            path.endsWith(".mp4") || path.endsWith(".m4v") -> "video/mp4"
            path.endsWith(".webm") -> "video/webm"
            path.endsWith(".mkv") -> "video/x-matroska"
            path.endsWith(".ts") -> "video/mp2t"
            path.endsWith(".mp3") -> "audio/mpeg"
            path.endsWith(".aac") -> "audio/aac"
            else -> "video/mp4"
        }
    }

    fun play(context: Context) {
        runCatching { remoteClient(context)?.play() }
        refreshState(context)
    }

    fun pause(context: Context) {
        runCatching { remoteClient(context)?.pause() }
        refreshState(context)
    }

    fun seekTo(
        context: Context,
        positionMs: Long,
    ) {
        runCatching { remoteClient(context)?.seek(positionMs.coerceAtLeast(0)) }
        refreshState(context)
    }

    /** Parar a transmissão: encerra a sessão e retoma o local na posição da TV. */
    fun stop(context: Context) {
        val position = _state.value.positionMs
        runCatching { remoteClient(context)?.stop() }
        runCatching {
            castContext(context)?.sessionManager?.endCurrentSession(true)
        }
        resumeLocal(position)
    }

    fun setVolume(
        context: Context,
        volume: Float,
    ) {
        runCatching { session(context)?.setVolume(volume.coerceIn(0f, 1f).toDouble()) }
        _state.value = _state.value.copy(volume = volume.coerceIn(0f, 1f))
    }

    private fun resumeLocal(positionMs: Long) {
        val controller = PlayerHolder.peek() ?: return
        if (PlayerHolder.nowPlaying == null) return
        if (positionMs > 0) controller.seekTo(positionMs)
        controller.play()
    }

    /** Relê o estado da sessão (a barra chama a cada segundo enquanto visível). */
    fun refreshState(context: Context) {
        val castSession = session(context)
        val client = castSession?.remoteMediaClient
        if (castSession == null || !castSession.isConnected) {
            if (_state.value.connected) _state.value = CastState()
            return
        }
        val status = client?.mediaStatus
        _state.value =
            CastState(
                connected = true,
                deviceName = castSession.castDevice?.friendlyName,
                title = castTitle ?: PlayerHolder.nowPlaying?.title,
                isPlaying = status?.playerState == MediaStatus.PLAYER_STATE_PLAYING,
                positionMs = client?.approximateStreamPosition ?: 0,
                durationMs = client?.streamDuration?.coerceAtLeast(0) ?: 0,
                volume = castSession.volume.toFloat().coerceIn(0f, 1f),
            )
    }

    private fun ensureSessionListener(context: Context) {
        if (sessionListenerRegistered) return
        val castContext = castContext(context) ?: return
        sessionListenerRegistered = true
        val appContext = context.applicationContext
        castContext.sessionManager.addSessionManagerListener(
            object : SessionManagerListener<CastSession> {
                override fun onSessionStarted(
                    session: CastSession,
                    sessionId: String,
                ) {
                    registerRemoteCallback(appContext)
                    loadPending(appContext)
                    refreshState(appContext)
                }

                override fun onSessionResumed(
                    session: CastSession,
                    wasSuspended: Boolean,
                ) {
                    registerRemoteCallback(appContext)
                    loadPending(appContext)
                    refreshState(appContext)
                }

                override fun onSessionEnded(
                    session: CastSession,
                    error: Int,
                ) {
                    val position = _state.value.positionMs
                    _state.value = CastState()
                    resumeLocal(position)
                }

                override fun onSessionStarting(session: CastSession) = Unit

                override fun onSessionStartFailed(
                    session: CastSession,
                    error: Int,
                ) {
                    pendingLoad = null
                    CrashCapture.recordEvent(
                        kind = "Chromecast",
                        detail = "Sessão Cast falhou ao iniciar (código $error)",
                        promoteToReport = false,
                    )
                }

                override fun onSessionEnding(session: CastSession) = Unit

                override fun onSessionResuming(
                    session: CastSession,
                    sessionId: String,
                ) = Unit

                override fun onSessionResumeFailed(
                    session: CastSession,
                    error: Int,
                ) = Unit

                override fun onSessionSuspended(
                    session: CastSession,
                    reason: Int,
                ) = Unit
            },
            CastSession::class.java,
        )
    }

    private fun registerRemoteCallback(context: Context) {
        val client = remoteClient(context) ?: return
        val callback =
            object : RemoteMediaClient.Callback() {
                override fun onStatusUpdated() {
                    refreshState(context)
                }

                override fun onMetadataUpdated() {
                    refreshState(context)
                }
            }
        remoteCallback?.let { runCatching { client.unregisterCallback(it) } }
        remoteCallback = callback
        runCatching { client.registerCallback(callback) }
    }
}

/**
 * Diálogo "Transmitir pra TV": lista as TVs encontradas (alvos grandes,
 * legível de longe, focável por controle remoto). Sem TV na rede, oferece o
 * espelhamento do sistema — nenhum botão morto.
 */
@Composable
fun CastDeviceDialog(
    onDismiss: () -> Unit,
    onMirrorFallback: () -> Unit,
) {
    val context = LocalContext.current
    var routes by remember { mutableStateOf<List<MediaRouter.RouteInfo>>(emptyList()) }
    val nowPlaying by PlayerHolder.nowPlayingFlow.collectAsState()
    val controller = remember { PlayerHolder.peek() }

    LaunchedEffect(Unit) {
        CastController.startDiscovery(context)
        while (true) {
            routes = CastController.devices(context)
            delay(1000)
        }
    }
    DisposableEffect(Unit) {
        onDispose { CastController.stopDiscovery(context) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📺 Transmitir pra TV", fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val np = nowPlaying
                when {
                    np == null -> Text("Nada tocando pra transmitir. Toque um canal ou filme primeiro.", fontSize = 16.sp)
                    routes.isEmpty() ->
                        Text(
                            "Procurando TVs na rede… Se nenhuma aparecer, confira se a TV/Chromecast " +
                                "está ligado e na mesma rede Wi-Fi.",
                            fontSize = 16.sp,
                        )
                    else ->
                        routes.forEach { route ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF262636))
                                    .tvFocusClickable(shape = RoundedCornerShape(10.dp), focusedScale = 1.03f) {
                                        CastController.connectAndPlay(
                                            context = context,
                                            route = route,
                                            url = np.url,
                                            title = np.title,
                                            imageUrl = np.image,
                                            positionMs = controller?.currentPosition() ?: 0,
                                            isLive = np.kind == "live",
                                        )
                                        onDismiss()
                                    }.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("📺", fontSize = 24.sp)
                                Spacer(Modifier.width(12.dp))
                                Text(route.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = onMirrorFallback,
            ) { Text("Espelhar a tela", fontSize = 16.sp) }
        },
        dismissButton = {
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = onDismiss) { Text("Fechar", fontSize = 16.sp) }
        },
    )
}

/**
 * Barra de controle do Cast (aparece transmitindo): TV, título, play/pause,
 * seek, volume e parar. Alvos grandes pra TV/controle remoto.
 */
@Composable
fun CastControlBar(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val castState by CastController.state.collectAsState()
    if (!castState.connected) return

    LaunchedEffect(Unit) {
        while (true) {
            CastController.refreshState(context)
            delay(1000)
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xE61C1C27))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "📺 ${castState.deviceName ?: "TV"} · ${castState.title ?: ""}",
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        if (castState.durationMs > 0) {
            var dragging by remember { mutableStateOf(false) }
            var dragValue by remember { mutableStateOf(0f) }
            Slider(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.02f),
                value =
                    if (dragging) {
                        dragValue
                    } else {
                        (castState.positionMs.toFloat() / castState.durationMs.toFloat()).coerceIn(0f, 1f)
                    },
                onValueChange = { fraction ->
                    dragging = true
                    dragValue = fraction
                },
                onValueChangeFinished = {
                    CastController.seekTo(context, (dragValue * castState.durationMs).toLong())
                    dragging = false
                },
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CastBarButton(if (castState.isPlaying) "⏸" else "▶") {
                if (castState.isPlaying) CastController.pause(context) else CastController.play(context)
            }
            if (castState.durationMs > 0) {
                CastBarButton("⏪") { CastController.seekTo(context, castState.positionMs - 10_000) }
                CastBarButton("⏩") { CastController.seekTo(context, castState.positionMs + 10_000) }
            }
            Text("🔊", fontSize = 20.sp)
            Slider(
                value = castState.volume,
                onValueChange = { CastController.setVolume(context, it) },
                modifier = Modifier.weight(1f).tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.02f),
            )
            CastBarButton("⏹") { CastController.stop(context) }
        }
    }
}

@Composable
private fun CastBarButton(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(Color(0xFF2B2B3A))
            .tvFocusClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 24.sp)
    }
}
