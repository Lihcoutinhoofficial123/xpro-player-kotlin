package com.streamplayer.app.feature.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.ui.AspectRatioFrameLayout
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.RotationHintOverlay
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.designsystem.tvFocusHighlight
import com.streamplayer.app.integrations.PlayerSkin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Visual de cada layout de player (Configurações → Player → Layout do player). */
private data class SkinColors(
    val accent: Color,
    val playBg: Color,
    val topBar: Color,
)

private const val XPRO_ACCENT_ARGB: Long = 0xFFFF1E29
private const val BRAND_RED_ARGB: Long = 0xFFE50914
private const val PRIME_BLUE_ARGB: Long = 0xFF00A8E1
private const val PRIME_TOP_ARGB: Long = 0xFF0F171E
private const val MS_PER_SECOND: Long = 1000
private const val NEXT_EPISODE_COUNTDOWN_SECONDS: Int = 10
private const val SECONDS_PER_HOUR: Long = 3600
private const val SECONDS_PER_MINUTE: Long = 60

private fun skinColors(skin: PlayerSkin): SkinColors =
    when (skin) {
        // X Pro (padrão): vermelho da marca, botões em pílula.
        PlayerSkin.XPRO -> SkinColors(Color(XPRO_ACCENT_ARGB), Color(BRAND_RED_ARGB), Color.Black.copy(alpha = 0.55f))
        // Netflix: minimalista, branco sobre preto, barra fina vermelha.
        PlayerSkin.NETFLIX -> SkinColors(Color(BRAND_RED_ARGB), Color.White.copy(alpha = 0.16f), Color.Black.copy(alpha = 0.35f))
        // Prime Video: azul Prime nos controles e na barra de progresso.
        PlayerSkin.PRIME -> SkinColors(Color(PRIME_BLUE_ARGB), Color(PRIME_BLUE_ARGB), Color(PRIME_TOP_ARGB).copy(alpha = 0.85f))
    }

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "00:00"
    val totalSec = ms / MS_PER_SECOND
    val h = totalSec / SECONDS_PER_HOUR
    val m = (totalSec % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val s = totalSec % SECONDS_PER_MINUTE
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, s)
    } else {
        "%02d:%02d".format(m, s)
    }
}

/**
 * TELA CHEIA DE VERDADE (v2): Activity própria, fundo preto, modo imersivo —
 * igual ao app atual (lá é a PlayerActivity do plugin nativo).
 *
 * Fluxo do Willian:
 * - Filme/série/episódio abrem DIRETO aqui.
 * - Voltar fecha SÓ o player e devolve o detalhe — e o vídeo SEGUE no player
 *   pequeno dentro do detalhe (a reprodução NÃO para ao sair da tela cheia).
 * - Ao vivo em tela cheia: Voltar devolve a tela do Ao Vivo com o player pequeno.
 * - O progresso do VOD é salvo a cada ~10s e ao sair (continuar assistindo).
 */
class PlayerActivity : ComponentActivity() {
    private companion object {
        const val PIP_ASPECT_WIDTH: Int = 16
        const val PIP_ASPECT_HEIGHT: Int = 9
    }

    private val controller: PlayerController by lazy { PlayerHolder.controller(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerHolder.fullscreenOpen = true
        com.streamplayer.app.feature.diagnostics.CrashCapture
            .breadcrumb("Player em tela cheia", "assistir em tela cheia")
        enterImmersive()
        setContent { PlayerScreen(controller, onPip = { enterPip() }) { finish() } }
    }

    /**
     * Foreground DE VERDADE (v2.9): a tela cheia é activity própria — sem
     * isto, a MainActivity pausada marcava "segundo plano" durante toda a
     * tela cheia e o vigia de congelamento ficava cego (ou a trilha mentia).
     * A troca de activity dá carência ao vigia (anexo de superfície).
     */
    override fun onResume() {
        super.onResume()
        com.streamplayer.app.feature.diagnostics.CrashCapture
            .setForeground(true, "PlayerActivity")
        PlayerHolder.noteActivityTransition()
    }

    override fun onPause() {
        // Em PiP o vídeo segue visível na janelinha: não é segundo plano.
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        if (!inPip) {
            com.streamplayer.app.feature.diagnostics.CrashCapture
                .setForeground(false, "PlayerActivity")
        }
        PlayerHolder.noteActivityTransition()
        super.onPause()
    }

    /** Botão PiP da tela cheia: janela flutuante (onde o aparelho suporta). */
    fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching {
            enterPictureInPictureMode(
                PictureInPictureParams
                    .Builder()
                    .setAspectRatio(Rational(PIP_ASPECT_WIDTH, PIP_ASPECT_HEIGHT))
                    .build(),
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersive()
    }

    private fun enterImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && controller.player.isPlaying) {
            runCatching {
                enterPictureInPictureMode(
                    PictureInPictureParams
                        .Builder()
                        .setAspectRatio(Rational(PIP_ASPECT_WIDTH, PIP_ASPECT_HEIGHT))
                        .build(),
                )
            }
        }
    }

    override fun onDestroy() {
        PlayerHolder.fullscreenOpen = false
        // Sair da tela cheia NUNCA pode derrubar o app (v2.1): cada passo é
        // protegido — um erro ao salvar o progresso ou parar um canal órfão
        // não impede a saída nem a abertura seguinte.
        runCatching { reportProgress() }
        // Ao vivo sem player pequeno esperando (veio de Esportes/Busca): para o
        // canal ao sair da tela cheia, em vez de ficar tocando invisível.
        runCatching {
            val np = PlayerHolder.nowPlaying
            val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
            val orphanLive = np?.kind == "live" && !PlayerHolder.liveSurfacePresent && !inPip
            if (np != null && orphanLive) {
                controller.stop()
                PlayerHolder.nowPlaying = null
            }
        }
        // Dono único de superfície (v2.2): ao fechar, o player pequeno volta
        // a ficar ativo e reassume o vídeo pela arbitragem do PlayerHolder —
        // sem broadcast de re-anexo pra superfície escondida.
        com.streamplayer.app.feature.diagnostics.CrashCapture
            .action("sair da tela cheia")
        com.streamplayer.app.feature.diagnostics.CrashCapture
            .trace("Player", "saiu da tela cheia: ${PlayerHolder.nowPlaying?.title ?: ""}")
        super.onDestroy()
    }

    private fun reportProgress() {
        val np = PlayerHolder.nowPlaying ?: return
        if (np.kind == "live") return
        PlayerHolder.onProgress?.invoke(np, controller.currentPosition(), controller.duration())
    }
}

@Composable
private fun PlayerScreen(
    controller: PlayerController,
    onPip: () -> Unit,
    onExit: () -> Unit,
) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as XProApp
    val settings = remember { app.settings }
    val skin by settings.playerSkin.collectAsState(initial = PlayerSkin.XPRO)
    val autoNext by settings.autoNextEpisode.collectAsState(initial = true)
    val sleepMin by settings.sleepTimerMin.collectAsState(initial = 0)
    val colors = skinColors(skin)

    val nowPlaying by PlayerHolder.nowPlayingFlow.collectAsState()
    val state by controller.state.collectAsState()
    var controlsVisible by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }
    var showTracks by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var showCast by remember { mutableStateOf(false) }
    var sleepLeftMs by remember { mutableLongStateOf(0L) }
    // Próximo episódio com contagem regressiva visível + cancelar (v2.3).
    var nextCandidate by remember { mutableStateOf<com.streamplayer.app.ui.NowPlaying?>(null) }
    var nextCountdown by remember { mutableIntStateOf(0) }
    var nextJob by remember { mutableStateOf<Job?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val subtitleLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val name = queryDisplayName(context, uri) ?: "legenda.srt"
                if (name.endsWith(".srt", ignoreCase = true) || name.endsWith(".vtt", ignoreCase = true)) {
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                    controller.applyExternalSubtitle(uri, name)
                    Toast.makeText(context, "Legenda aplicada: $name", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Escolha um arquivo de legenda .srt ou .vtt", Toast.LENGTH_LONG).show()
                }
            }
        }

    val np = nowPlaying
    val isLive = np?.kind == "live"

    PositionTickerEffect(controller = controller, np = np, dragging = dragging) { pos, dur ->
        positionMs = pos
        durationMs = dur
    }
    AutoHideControlsEffect(visible = controlsVisible, isPlaying = state.isPlaying) { controlsVisible = false }
    NextEpisodeEffect(
        ended = state.ended,
        autoNext = autoNext,
        np = np,
        controller = controller,
        onCandidate = { candidate, job ->
            nextCandidate = candidate
            nextJob = job
        },
        onCountdown = { nextCountdown = it },
        onFired = {
            nextCandidate = null
            nextCountdown = 0
            nextJob = null
        },
    )
    SleepTimerEffect(sleepMin = sleepMin, controller = controller, onExit = onExit) { sleepLeftMs = it }

    BackHandler { onExit() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Toque mostra/esconde os controles, mas esta área NÃO entra
            // na navegação do controle: o foco da TV é dos botões.
            .focusProperties { canFocus = false }
            .clickable { controlsVisible = !controlsVisible },
    ) {
        PlayerSurface(controller = controller, modifier = Modifier.fillMaxSize(), useController = false)

        PlayerCenterState(controller = controller, state = state, colors = colors, onExit = onExit)

        if (controlsVisible && state.error == null) {
            PlayerControls(
                controller = controller,
                state = state,
                colors = colors,
                np = np,
                isLive = isLive,
                sleepMin = sleepMin,
                sleepLeftMs = sleepLeftMs,
                positionMs = positionMs,
                durationMs = durationMs,
                dragging = dragging,
                dragValue = dragValue,
                onPlayPause = {
                    if (state.isPlaying) controller.pause() else controller.play()
                    controlsVisible = true
                },
                onSeekChange = {
                    dragging = true
                    dragValue = it
                },
                onSeekFinished = {
                    controller.seekTo((dragValue * durationMs).toLong())
                    dragging = false
                },
                onShowTracks = { showTracks = true },
                onShowMore = { showMore = true },
                onShowCast = { showCast = true },
                onExit = onExit,
            )
        }

        // Barra do Chromecast: visível enquanto transmite, mesmo com os
        // controles escondidos — é o controle da TV.
        CastControlBar(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 96.dp),
        )

        // Próximo episódio: contagem regressiva visível + cancelar (v2.3).
        nextCandidate?.let { candidate ->
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 110.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE61C1C27))
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Próximo episódio em ${nextCountdown}s", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(candidate.title, color = Color(0xFFD4D4D8), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                        nextJob?.cancel()
                        nextJob = null
                        nextCandidate = null
                        nextCountdown = 0
                        PlayerHolder.nowPlaying = candidate
                        controller.load(candidate.url, 0, title = candidate.title, kind = candidate.kind)
                    }) { Text("▶ Assistir agora", color = colors.accent, fontSize = 17.sp) }
                    TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                        nextJob?.cancel()
                        nextJob = null
                        nextCandidate = null
                        nextCountdown = 0
                    }) { Text("Cancelar", color = Color.White, fontSize = 17.sp) }
                }
            }
        }

        if (np != null && np.kind != "live") {
            RotationHintOverlay()
        }
    }

    if (showTracks) {
        TracksDialog(controller = controller, accent = colors.accent) { showTracks = false }
    }
    if (showMore) {
        PlayerMoreDialog(
            controller = controller,
            accent = colors.accent,
            onDismiss = { showMore = false },
            onShowCast = {
                showMore = false
                showCast = true
            },
            onShowStats = {
                showMore = false
                showStats = true
            },
            onPip = {
                showMore = false
                onPip()
            },
            onPickSubtitle = {
                showMore = false
                subtitleLauncher.launch(arrayOf("*/*"))
            },
        )
    }
    if (showStats) {
        PlayerStatsDialog(controller = controller, accent = colors.accent) { showStats = false }
    }
    if (showCast) {
        CastDeviceDialog(
            onDismiss = { showCast = false },
            onMirrorFallback = {
                showCast = false
                ExternalActions.openCastSettings(context)
            },
        )
    }
}

/** Nome do arquivo escolhido no SAF (pra saber se é .srt/.vtt e rotular). */
private fun queryDisplayName(
    context: Context,
    uri: Uri,
): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

@Composable
private fun PositionTickerEffect(
    controller: PlayerController,
    np: com.streamplayer.app.ui.NowPlaying?,
    dragging: Boolean,
    onTick: (Long, Long) -> Unit,
) {
    // Relógio de posição + salvamento do progresso (VOD) a cada ~10s.
    LaunchedEffect(np?.itemId) {
        var ticks = 0
        while (true) {
            delay(500)
            if (!dragging) {
                onTick(controller.currentPosition(), controller.duration())
            }
            ticks++
            if (ticks % 20 == 0 && np != null && np.kind != "live") {
                PlayerHolder.onProgress?.invoke(np, controller.currentPosition(), controller.duration())
            }
        }
    }
}

@Composable
private fun AutoHideControlsEffect(
    visible: Boolean,
    isPlaying: Boolean,
    onHide: () -> Unit,
) {
    // Some com os controles sozinho depois de ~3,5s tocando.
    LaunchedEffect(visible, isPlaying) {
        if (visible && isPlaying) {
            delay(3500)
            onHide()
        }
    }
}

@Composable
private fun NextEpisodeEffect(
    ended: Boolean,
    autoNext: Boolean,
    np: com.streamplayer.app.ui.NowPlaying?,
    controller: PlayerController,
    onCandidate: (com.streamplayer.app.ui.NowPlaying, Job) -> Unit,
    onCountdown: (Int) -> Unit,
    onFired: () -> Unit,
) {
    // Próximo episódio automático com CONTAGEM REGRESSIVA visível (10s) e
    // cancelar — e sem repetir o mesmo episódio: a guarda do PlayerHolder
    // (claimAutoNext) consome cada episódio uma vez só, mesmo se o provider
    // da tela da série devolver o mesmo "próximo" de novo.
    LaunchedEffect(ended, autoNext, np?.itemId) {
        if (ended && autoNext && np?.kind == "episode") {
            val next = PlayerHolder.nextEpisodeProvider?.invoke()
            val canAutoNext =
                next != null && next.url.isNotBlank() && next.itemId != np.itemId
            if (next != null && canAutoNext && PlayerHolder.claimAutoNext(next)) {
                val job =
                    launch {
                        for (seconds in NEXT_EPISODE_COUNTDOWN_SECONDS downTo 1) {
                            onCountdown(seconds)
                            delay(1000)
                        }
                        PlayerHolder.nowPlaying = next
                        controller.load(next.url, 0, title = next.title, kind = next.kind)
                        onFired()
                    }
                onCandidate(next, job)
            }
        }
    }
}

@Composable
private fun SleepTimerEffect(
    sleepMin: Int,
    controller: PlayerController,
    onExit: () -> Unit,
    onLeftChange: (Long) -> Unit,
) {
    // Sleep timer: pausa e sai quando zera.
    LaunchedEffect(sleepMin) {
        var leftMs = sleepMin * 60_000L
        onLeftChange(leftMs)
        while (sleepMin > 0 && leftMs > 0) {
            delay(1000)
            leftMs -= 1000
            onLeftChange(leftMs)
        }
        if (sleepMin > 0) {
            controller.pause()
            onExit()
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PlayerCenterState(
    controller: PlayerController,
    state: PlayerState,
    colors: SkinColors,
    onExit: () -> Unit,
) {
    if (state.isBuffering) {
        CircularProgressIndicator(
            color = colors.accent,
            modifier = Modifier.align(Alignment.Center).size(54.dp),
        )
    }

    state.error?.let { err ->
        Column(
            Modifier.align(Alignment.Center).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(err, color = Color.White, fontSize = 15.sp)
            // Código técnico pequeno embaixo (diagnóstico v2.2): a mensagem é
            // limpa, mas o código ajuda a caçar a causa pelo print.
            state.errorCode?.let { code ->
                Text(code, color = Color(0xFF9CA3AF), fontSize = 11.sp)
            }
            // Recuperação esgotada avisa e oferece tentar de novo (v2.9) —
            // zera os contadores e recarrega (ao vivo, na borda).
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = { controller.retry() }) {
                Text("🔄 Tentar de novo", color = colors.accent, fontSize = 16.sp)
            }
            TextButton(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = onExit,
            ) { Text("Voltar", color = colors.accent, fontSize = 16.sp) }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PlayerControls(
    controller: PlayerController,
    state: PlayerState,
    colors: SkinColors,
    np: com.streamplayer.app.ui.NowPlaying?,
    isLive: Boolean,
    sleepMin: Int,
    sleepLeftMs: Long,
    positionMs: Long,
    durationMs: Long,
    dragging: Boolean,
    dragValue: Float,
    onPlayPause: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onShowTracks: () -> Unit,
    onShowMore: () -> Unit,
    onShowCast: () -> Unit,
    onExit: () -> Unit,
) {
    // Barra superior: voltar + título + sleep (quando ativo)
    Row(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(colors.topBar, Color.Transparent)))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ControlButton("←", colors) { onExit() }
        Text(
            text = np?.title ?: "",
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        if (sleepMin > 0) {
            Text("🌙 ${formatTime(sleepLeftMs)}", color = Color.White, fontSize = 12.sp)
        }
        ControlButton("🎧", colors) { onShowTracks() }
        ControlButton("📺", colors) { onShowCast() }
        ControlButton("⋯", colors) { onShowMore() }
    }

    PlayerBottomBar(
        controller = controller,
        state = state,
        colors = colors,
        np = np,
        isLive = isLive,
        positionMs = positionMs,
        durationMs = durationMs,
        dragging = dragging,
        dragValue = dragValue,
        onPlayPause = onPlayPause,
        onSeekChange = onSeekChange,
        onSeekFinished = onSeekFinished,
        onExit = onExit,
    )
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PlayerBottomBar(
    controller: PlayerController,
    state: PlayerState,
    colors: SkinColors,
    np: com.streamplayer.app.ui.NowPlaying?,
    isLive: Boolean,
    positionMs: Long,
    durationMs: Long,
    dragging: Boolean,
    dragValue: Float,
    onPlayPause: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onExit: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Barra inferior: progresso + tempos + transporte
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, colors.topBar)))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (!isLive && durationMs > 0) {
            val value = if (dragging) dragValue else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            Slider(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp), focusedScale = 1.02f),
                value = value,
                onValueChange = onSeekChange,
                onValueChangeFinished = onSeekFinished,
                colors =
                    SliderDefaults.colors(
                        thumbColor = colors.accent,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.35f),
                    ),
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ControlButton(if (state.isPlaying) "⏸" else "▶", colors, big = true) { onPlayPause() }
            if (!isLive) {
                ControlButton("⏪", colors) { controller.seekBy(-10_000) }
                ControlButton("⏩", colors) { controller.seekBy(10_000) }
            }
            if (isLive) {
                // Canal anterior/seguinte: quem sabe a lista é a tela do Ao
                // Vivo (PlayerHolder.channelNavigator). Sem registro, some.
                val navigator by PlayerHolder.channelNavigatorFlow.collectAsState()
                if (navigator != null) {
                    ControlButton("⏮", colors) {
                        navigator?.invoke(-1)?.let { channel ->
                            if (channel.url.isBlank()) {
                                android.widget.Toast
                                    .makeText(
                                        context,
                                        "Este canal não abriu nesta lista.",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                            } else {
                                PlayerHolder.nowPlaying = channel
                                controller.load(channel.url, 0, isLive = true, title = channel.title, kind = channel.kind)
                            }
                        }
                    }
                    ControlButton("⏭", colors) {
                        navigator?.invoke(1)?.let { channel ->
                            if (channel.url.isBlank()) {
                                android.widget.Toast
                                    .makeText(
                                        context,
                                        "Este canal não abriu nesta lista.",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                            } else {
                                PlayerHolder.nowPlaying = channel
                                controller.load(channel.url, 0, isLive = true, title = channel.title, kind = channel.kind)
                            }
                        }
                    }
                }
            }
            Text(
                text =
                    if (isLive) {
                        "AO VIVO"
                    } else {
                        "${formatTime(if (dragging) (dragValue * durationMs).toLong() else positionMs)} / ${formatTime(durationMs)}"
                    },
                color = Color.White,
                fontSize = 12.sp,
            )
            Spacer(Modifier.weight(1f))
            if (np?.kind == "episode" && PlayerHolder.nextEpisodeProvider != null) {
                ControlButton("⏭", colors) {
                    PlayerHolder.nextEpisodeProvider?.invoke()?.let { next ->
                        if (next.url.isBlank()) {
                            android.widget.Toast
                                .makeText(
                                    context,
                                    "O próximo episódio não abriu nesta lista.",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                        } else {
                            // Manual também consome a guarda: o automático não
                            // repete este episódio no fim dele.
                            PlayerHolder.claimAutoNext(next)
                            PlayerHolder.nowPlaying = next
                            controller.load(next.url, 0, title = next.title, kind = next.kind)
                        }
                    }
                }
            }
            // Recarregar/reconectar manual (canal travou, rede voltou).
            ControlButton("🔄", colors) { controller.reload() }
            ControlButton("✕", colors) {
                // Parar de verdade: salva o progresso, para e limpa.
                if (np != null && np.kind != "live") {
                    PlayerHolder.onProgress?.invoke(np, controller.currentPosition(), controller.duration())
                }
                controller.stop()
                PlayerHolder.nowPlaying = null
                onExit()
            }
        }
    }
}

@Composable
private fun ControlButton(
    label: String,
    colors: SkinColors,
    big: Boolean = false,
    onClick: () -> Unit,
) {
    // TV primeiro: alvo grande e anel de foco bem visível pro controle
    // remoto (D-pad) — legível de longe, sem caçar o botão.
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(if (big) 64.dp else 52.dp)
            .clip(CircleShape)
            .background(colors.playBg.copy(alpha = if (big) 0.9f else 0.45f))
            .border(
                width = if (focused) 3.dp else 0.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = CircleShape,
            ).onFocusChanged { focused = it.isFocused }
            .tvFocusClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = if (big) 26.sp else 20.sp)
    }
}

/** Menu 🎧 Áudio e legendas: trilhas REAIS do conteúdo (Media3 Tracks). */
@Composable
private fun TracksDialog(
    controller: PlayerController,
    accent: Color,
    onDismiss: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val tracks = state.tracks
    val audioGroups =
        remember(tracks) {
            tracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO }.orEmpty()
        }
    val textGroups =
        remember(tracks) {
            tracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT }.orEmpty()
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Áudio e legendas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (audioGroups.isEmpty() && textGroups.isEmpty()) {
                    Text("Este conteúdo não oferece outras trilhas.")
                }
                if (audioGroups.isNotEmpty()) {
                    Text("Áudio", fontWeight = FontWeight.Bold)
                    audioGroups.forEachIndexed { gi, group ->
                        val fmt = group.getTrackFormat(0)
                        val label = fmt.label ?: fmt.language ?: "Faixa ${gi + 1}"
                        TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                            controller.selectTrack(group, 0)
                            onDismiss()
                        }) { Text("🔊 $label", color = accent) }
                    }
                }
                if (textGroups.isNotEmpty()) {
                    Text("Legendas", fontWeight = FontWeight.Bold)
                    TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                        controller.disableTextTracks()
                        onDismiss()
                    }) { Text("Desligadas", color = accent) }
                    textGroups.forEachIndexed { gi, group ->
                        val fmt = group.getTrackFormat(0)
                        val label = fmt.label ?: fmt.language ?: "Legenda ${gi + 1}"
                        TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = {
                            controller.enableTextTracks()
                            controller.selectTrack(group, 0)
                            onDismiss()
                        }) { Text("💬 $label", color = accent) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = onDismiss) { Text("Fechar", color = accent) }
        },
    )
}

/**
 * Menu ⋯ da tela cheia (v2.3) — TODOS os controles, nenhum botão morto:
 * recarregar, velocidade, Ajustar/Preencher, transmitir, PiP, legenda
 * externa, sincronia de áudio e Stats. Linhas grandes e focáveis por
 * controle remoto (TV primeiro).
 */
@Composable
private fun PlayerMoreDialog(
    controller: PlayerController,
    accent: Color,
    onDismiss: () -> Unit,
    onShowCast: () -> Unit,
    onShowStats: () -> Unit,
    onPip: () -> Unit,
    onPickSubtitle: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val resizeMode by PlayerHolder.resizeModeFlow.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val pipSupported =
        remember {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Controles do player", fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MoreRow("🔄 Recarregar / reconectar", accent) {
                    controller.reload()
                    onDismiss()
                }
                Text("⏩ Velocidade", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                        ChoiceChip(
                            label = "$speed×",
                            selected = state.playbackSpeed == speed,
                            accent = accent,
                        ) { controller.setPlaybackSpeed(speed) }
                    }
                }
                Text("🖥 Tela", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChoiceChip("Ajustar", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT, accent) {
                        PlayerHolder.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                    ChoiceChip("Preencher", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM, accent) {
                        PlayerHolder.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    }
                    ChoiceChip("Esticar", resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FILL, accent) {
                        PlayerHolder.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                    }
                }
                MoreRow("📺 Transmitir pra TV (Chromecast)", accent) { onShowCast() }
                if (pipSupported) {
                    MoreRow("🖼 Janela flutuante (PiP)", accent) { onPip() }
                }
                MoreRow(
                    if (state.externalSubtitleName != null) {
                        "💬 Legenda externa: ${state.externalSubtitleName} (trocar)"
                    } else {
                        "💬 Legenda externa (.srt/.vtt)"
                    },
                    accent,
                ) { onPickSubtitle() }
                if (state.externalSubtitleName != null) {
                    MoreRow("💬 Remover legenda externa", accent) { controller.clearExternalSubtitle() }
                }
                Text("🔊 Sincronia de áudio (atrasa o som)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChoiceChip("−100ms", selected = false, accent = accent) {
                        controller.setAudioDelayMs(state.audioDelayMs - 100)
                    }
                    Text("${state.audioDelayMs}ms", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    ChoiceChip("+100ms", selected = false, accent = accent) {
                        controller.setAudioDelayMs(state.audioDelayMs + 100)
                    }
                    if (state.audioDelayMs > 0) {
                        ChoiceChip("Zerar", selected = false, accent = accent) {
                            controller.setAudioDelayMs(0)
                        }
                    }
                }
                Text(
                    "Use quando o som sai antes da imagem (boca mexe depois da fala).",
                    fontSize = 13.sp,
                    color = Color(0xFF9CA3AF),
                )
                MoreRow("📊 Stats (decoder, resolução, bitrate)", accent) { onShowStats() }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = onDismiss,
            ) { Text("Fechar", color = accent, fontSize = 17.sp) }
        },
    )
}

@Composable
private fun MoreRow(
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) accent.copy(alpha = 0.35f) else Color(0xFF262636))
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = RoundedCornerShape(10.dp),
            ).onFocusChanged { focused = it.isFocused }
            .tvFocusClickable(shape = RoundedCornerShape(10.dp), focusedScale = 1.03f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(label, color = Color.White, fontSize = 17.sp)
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) accent else Color(0xFF262636))
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = RoundedCornerShape(20.dp),
            ).onFocusChanged { focused = it.isFocused }
            .tvFocusClickable(shape = RoundedCornerShape(20.dp), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, color = Color.White, fontSize = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

/** Stats ao vivo do player (atualiza a cada segundo) — sem URL. */
@Composable
private fun PlayerStatsDialog(
    controller: PlayerController,
    accent: Color,
    onDismiss: () -> Unit,
) {
    var stats by remember { mutableStateOf(controller.statsText()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            stats = controller.statsText()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📊 Stats", fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = { Text(stats, fontSize = 16.sp) },
        confirmButton = {
            TextButton(
                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)),
                onClick = onDismiss,
            ) { Text("Fechar", color = accent, fontSize = 17.sp) }
        },
    )
}
