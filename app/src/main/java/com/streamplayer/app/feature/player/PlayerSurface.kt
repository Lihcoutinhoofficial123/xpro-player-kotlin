package com.streamplayer.app.feature.player

import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.streamplayer.app.XProApp
import com.streamplayer.app.integrations.CaptionSize
import com.streamplayer.app.integrations.SettingsStore
import com.streamplayer.core.SurfaceBindPolicy
import android.graphics.Color as AndroidColor

/**
 * Superfície de vídeo do Media3 dentro do Compose — com DONO ÚNICO (v2.2).
 *
 * Só a superfície ATIVA anexa ao motor (arbitragem do [PlayerHolder]): o
 * player pequeno fica inativo enquanto a tela cheia está aberta e vice-versa.
 * Na v2.1 as duas disputavam o mesmo ExoPlayer e a escondida roubava o vídeo
 * da tela cheia (frame congelado + som). Superfície inativa mostra só o
 * fundo preto; ao voltar a ser ativa, reassume a saída de vídeo.
 *
 * v2.3 — SÓ ANEXA COM A ANFITRIÃ RETOMADA (congelamento ao sair da tela
 * cheia): ao voltar da PlayerActivity, o detalhe recompunha e anexava ANTES
 * de a MainActivity retomar; a superfície ainda inválida roubava a saída, o
 * renderer travava (posição congelada) e a recuperação nascia sem vídeo.
 * Agora o anexo espera o ON_RESUME ([SurfaceBindPolicy]); pausar NÃO
 * desanexa (PiP fica PAUSED e o vídeo continua na janelinha).
 *
 * Fundo e shutter pretos (fora do 16:9 nunca aparece a tela de trás),
 * aparência da legenda das Configurações e modo Ajustar/Preencher do
 * [PlayerHolder] aplicados aqui (vale pro pequeno e pra tela cheia).
 */
@Composable
fun PlayerSurface(
    controller: PlayerController,
    modifier: Modifier = Modifier,
    useController: Boolean = true,
    keepContentOnPlayerReset: Boolean = true,
    active: Boolean = true,
) {
    val context = LocalContext.current
    val settings = remember { (context.applicationContext as XProApp).settings }
    val captionSize by settings.captionSize.collectAsStateWithLifecycle(initialValue = CaptionSize.MEDIA)
    val captionColor by settings.captionColorArgb.collectAsStateWithLifecycle(initialValue = SettingsStore.DEFAULT_CAPTION_COLOR)
    val captionBg by settings.captionBgArgb.collectAsStateWithLifecycle(initialValue = SettingsStore.DEFAULT_CAPTION_BG)
    val resizeMode by PlayerHolder.resizeModeFlow.collectAsStateWithLifecycle()
    var surfaceView by remember { mutableStateOf<PlayerView?>(null) }
    // Anfitriã retomada? Sem LifecycleOwner (preview/teste), assume retomada.
    var hostResumed by remember {
        mutableStateOf(
            (context as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true,
        )
    }

    DisposableEffect(controller) {
        controller.attach()
        onDispose { }
    }
    // Acompanha o ciclo de vida da anfitriã: ON_RESUME cumpre o anexo
    // pendente; ON_PAUSE só marca o estado, NUNCA desanexa (PiP).
    DisposableEffect(context, active) {
        val owner = context as? LifecycleOwner
        if (owner == null) {
            hostResumed = true
            onDispose { }
        } else {
            hostResumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            val observer =
                LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            hostResumed = true
                            if (SurfaceBindPolicy.shouldAttach(active, hostResumed = true)) {
                                surfaceView?.let { PlayerHolder.bindSurface(it) }
                            }
                        }
                        Lifecycle.Event.ON_PAUSE -> hostResumed = false
                        else -> Unit
                    }
                }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PlayerView(ctx).apply {
                setBackgroundColor(AndroidColor.BLACK)
                setShutterBackgroundColor(AndroidColor.BLACK)
                this.useController = useController
                setKeepContentOnPlayerReset(keepContentOnPlayerReset)
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                surfaceView = this
            }
        },
        update = { view ->
            surfaceView = view
            when {
                // Ativa + anfitriã retomada: assume a saída de vídeo.
                SurfaceBindPolicy.shouldAttach(active, hostResumed) -> PlayerHolder.bindSurface(view)
                // Inativa (tela cheia aberta): solta se for a dona.
                !active -> PlayerHolder.unbindSurface(view)
                // Ativa mas anfitriã ainda não retomou: NÃO anexa nem desanexa
                // — o ON_RESUME cumpre o anexo. Anexar aqui era o congelamento.
                else -> Unit
            }
            view.useController = useController
            view.resizeMode = resizeMode
            view.subtitleView?.let { subs ->
                subs.setFractionalTextSize(captionSize.fraction)
                subs.setStyle(
                    CaptionStyleCompat(
                        captionColor,
                        captionBg,
                        AndroidColor.TRANSPARENT,
                        CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                        AndroidColor.BLACK,
                        null,
                    ),
                )
            }
        },
        onRelease = { view ->
            // Só limpa a saída se esta view for a dona atual (arbitragem).
            PlayerHolder.unbindSurface(view)
            if (surfaceView === view) surfaceView = null
        },
    )
}
