package com.streamplayer.app.feature.player

import android.content.Context
import androidx.media3.ui.PlayerView
import com.streamplayer.app.feature.diagnostics.CrashCapture
import com.streamplayer.app.ui.NowPlaying
import com.streamplayer.core.Diagnostics
import com.streamplayer.core.SurfaceOwner
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.ref.WeakReference

/**
 * Dono ÚNICO do [PlayerController] da sessão E da saída de vídeo.
 *
 * v2.2 — DONO ÚNICO DE SUPERFÍCIE (causa provada do defeito da v2.1):
 * o player pequeno do detalhe e a tela cheia ficavam vivos ao mesmo tempo
 * disputando o mesmo ExoPlayer, e o protocolo de re-anexo mandava o token em
 * broadcast pra TODAS as superfícies — inclusive a escondida, na Activity
 * parada. A escondida roubava o vídeo da tela cheia (frame congelado + som
 * tocando, "na tela pequena estava rodando") e nunca devolvia; na saída, a
 * corrida inversa apagava o vídeo do pequeno. Agora vale a arbitragem do
 * [SurfaceOwner]: só UMA view anexa por vez; quem assume desanexa o anterior
 * antes; quem não é dono nunca limpa a saída alheia.
 *
 * O motor também só nasce no primeiro uso de verdade (primeiro play): abrir
 * o app não constrói ExoPlayer nenhum.
 */
@Suppress("TooManyFunctions") // dono único do motor/superfície/diagnóstico
object PlayerHolder {
    init {
        // Diagnóstico com nome (v2.9): registrado na inicialização do
        // holder, antes mesmo de o motor nascer — o cabeçalho de todo
        // evento passa a dizer qual canal/filme estava tocando.
        CrashCapture.contentProvider = { contentLabelText() }
        CrashCapture.playerStateProvider = { playerStateText() }
    }

    @Volatile
    private var controllerRef: PlayerController? = null

    /** O que está tocando agora — fonte única, lida pelo PlayerViewModel e pela PlayerActivity. */
    val nowPlayingFlow = MutableStateFlow<NowPlaying?>(null)

    /** Estado do player observável SEM criar o motor (o controller escreve aqui). */
    val playerStateFlow = MutableStateFlow(PlayerState())

    var nowPlaying: NowPlaying?
        get() = nowPlayingFlow.value
        set(value) {
            nowPlayingFlow.value = value
        }

    /**
     * Callback de progresso (item, posição, duração) — quem liga é a
     * MainActivity, pra salvar o "continuar assistindo".
     */
    @Volatile
    var onProgress: ((NowPlaying, Long, Long) -> Unit)? = null

    /** true enquanto a PlayerActivity está aberta (o detalhe não para o vídeo ao sair nesse caso). */
    val fullscreenOpenFlow = MutableStateFlow(false)

    var fullscreenOpen: Boolean
        get() = fullscreenOpenFlow.value
        set(value) {
            fullscreenOpenFlow.value = value
        }

    /**
     * true enquanto a tela do Ao Vivo (que tem o player pequeno) está composta.
     * Sair da tela cheia de um canal vindo de OUTRA tela (Esportes, Busca) para
     * o vídeo — sem player pequeno visível, ele não pode ficar tocando sozinho.
     */
    @Volatile
    var liveSurfacePresent: Boolean = false

    /**
     * Quem sabe o PRÓXIMO episódio (a tela da série registra ao tocar num episódio).
     * A PlayerActivity consulta no fim do episódio se o próximo automático estiver ligado.
     *
     * CONTRATO (v2.3): o provider tem que responder o próximo RELATIVO ao
     * episódio que está tocando AGORA ([nowPlaying]), não ao episódio tocado
     * na lista — senão ele devolve o mesmo episódio pra sempre. A guarda
     * [claimAutoNext] impede a repetição mesmo se o provider estiver preso.
     */
    @Volatile
    var nextEpisodeProvider: (() -> NowPlaying?)? = null

    // Guarda do próximo episódio automático: o último episódio já disparado
    // nunca dispara de novo (o provider da tela da série capturava o índice
    // do toque e devolvia o mesmo "próximo" no fim de cada episódio).
    @Volatile
    private var lastAutoNextKey: String? = null

    /**
     * Reivindica o disparo automático de [next]: true só na primeira vez pra
     * este episódio (chave = série + item + URL). A tela cheia chama antes de
     * contar/trocar; false = já foi, não repete.
     */
    fun claimAutoNext(next: NowPlaying): Boolean {
        val key = "${next.seriesId}|${next.itemId}|${next.url}"
        if (key == lastAutoNextKey) return false
        lastAutoNextKey = key
        return true
    }

    /** Esquece a guarda (novo toque manual num episódio pode disparar de novo). */
    fun resetAutoNextGuard() {
        lastAutoNextKey = null
    }

    /**
     * Canal anterior/seguinte do ao vivo (v2.3): a tela do Ao Vivo registra
     * quem sabe a lista de canais da categoria atual. Recebe a direção
     * (-1 anterior, +1 seguinte) e devolve o canal vizinho RELATIVO ao que
     * está tocando agora ([nowPlaying]), ou null se não houver (ponta da
     * lista/sem lista). Sem registro, os botões ⏮/⏭ da tela cheia somem.
     */
    val channelNavigatorFlow = MutableStateFlow<((direction: Int) -> NowPlaying?)?>(null)

    var channelNavigator: ((direction: Int) -> NowPlaying?)?
        get() = channelNavigatorFlow.value
        set(value) {
            channelNavigatorFlow.value = value
        }

    /**
     * Modo de tela do vídeo (Ajustar/Preencher/Esticar), compartilhado entre
     * o player pequeno e a tela cheia: trocar num lugar vale nos dois.
     * Valores = AspectRatioFrameLayout.RESIZE_MODE_* do Media3.
     */
    val resizeModeFlow = MutableStateFlow(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT)

    var resizeMode: Int
        get() = resizeModeFlow.value
        set(value) {
            resizeModeFlow.value = value
        }

    /**
     * Últimos ajustes de reprodução vindos das Configurações. O XProApp os
     * guarda aqui SEM criar o motor: o ExoPlayer só nasce no primeiro play,
     * já ajustado (abertura mais leve e sem um ponto de falha a mais).
     */
    @Volatile
    var pendingSettings: PlaybackSettings? = null

    // ---------- Arbitragem da superfície (dono único) ----------

    private val surfaceOwner = SurfaceOwner()
    private val viewsById = mutableMapOf<Int, WeakReference<PlayerView>>()

    /**
     * [view] assume a saída de vídeo: o dono anterior é desanexado ANTES e o
     * player é (re)atribuído a esta view — forçando o Media3 a apontar a
     * saída pra ela. Chamar só da thread principal.
     */
    fun bindSurface(view: PlayerView) {
        val id = System.identityHashCode(view)
        viewsById[id] = WeakReference(view)
        val previousId = surfaceOwner.bind(id)
        if (previousId != null) {
            viewsById.remove(previousId)?.get()?.player = null
            // A saída de vídeo trocou de dona: carência pro vigia de
            // congelamento não acusar durante o anexo (v2.9).
            controllerRef?.noteSurfaceTransition()
        }
        val player = controllerRef?.player
        if (view.player !== player) {
            view.player = null
            view.player = player
        }
    }

    /**
     * [view] está saindo (ou ficou inativa): só limpa a saída se ela for a
     * dona atual. Uma view velha sendo destruída NUNCA apaga o vídeo de quem
     * já assumiu — era metade do defeito da v2.1.
     */
    fun unbindSurface(view: PlayerView) {
        val id = System.identityHashCode(view)
        if (surfaceOwner.unbind(id)) {
            view.player = null
        }
        viewsById.remove(id)
    }

    /** Antes de reconstruir o motor: solta a view dona do motor velho (ela continua dona). */
    private fun detachOwnerView() {
        val ownerId = surfaceOwner.owner() ?: return
        viewsById[ownerId]?.get()?.player = null
    }

    /** Motor reconstruído (buffer/decoder/recuperação): a dona atual reanexa o player novo. */
    private fun rebindOwnerToNewPlayer() {
        val ownerId = surfaceOwner.owner() ?: return
        val view = viewsById[ownerId]?.get() ?: return
        view.player = null
        view.player = controllerRef?.player
    }

    // ---------- Motor ----------

    fun controller(context: Context): PlayerController =
        controllerRef ?: synchronized(this) {
            controllerRef ?: PlayerController(
                context.applicationContext,
                pendingSettings ?: PlaybackSettings(),
                playerStateFlow,
            ).also { created ->
                created.onEngineRebuilding = { detachOwnerView() }
                created.onEngineRebuilt = { rebindOwnerToNewPlayer() }
                controllerRef = created
            }
        }

    fun peek(): PlayerController? = controllerRef

    /**
     * Libera o motor de verdade (logout / fim da sessão): sem isso o processo
     * retido voltava com o codec travado e parecia que "o app não abre mais".
     */
    fun release() {
        val controller = controllerRef ?: return
        synchronized(this) {
            if (controllerRef !== controller) return
            controllerRef = null
        }
        val ownerId = surfaceOwner.owner()
        surfaceOwner.reset()
        if (ownerId != null) {
            viewsById.remove(ownerId)?.get()?.player = null
        }
        nowPlaying = null
        nextEpisodeProvider = null
        channelNavigator = null
        resetAutoNextGuard()
        playerStateFlow.value = PlayerState()
        runCatching { controller.release() }
    }

    /** Troca de activity (tela cheia ↔ principal): carência pro vigia. */
    fun noteActivityTransition() {
        controllerRef?.noteSurfaceTransition()
    }

    /** "canal ao vivo: X" / "filme: X" do que toca agora (sem URL). */
    private fun contentLabelText(): String? {
        val np = nowPlaying
        return Diagnostics.contentLabel(np?.kind, np?.title)
            ?: Diagnostics.contentLabel(playerStateFlow.value.kind, playerStateFlow.value.title)
    }

    /** Estado do player em texto seguro pro relatório (sem URL/credencial). */
    private fun playerStateText(): String {
        val controller = controllerRef ?: return "Player: motor não criado"
        val state = controller.state.value
        val np = nowPlaying
        return Diagnostics.formatPlayerEvent(
            event = "estado do player no travamento",
            errorCodeName = state.errorCode,
            causeChain = null,
            videoDecoder = state.videoDecoder,
            audioDecoder = state.audioDecoder,
            streamFormat = Diagnostics.streamFormatLabel(state.currentUrl),
            positionMs = controller.currentPosition(),
            durationMs = controller.duration(),
            contentTitle = np?.title ?: state.title,
            contentKind = np?.kind ?: state.kind,
        ) + "\nTocando: ${contentLabelText() ?: "nada"} · tela cheia aberta: $fullscreenOpen · " +
            "tocando=${state.isPlaying} carregando=${state.isBuffering}"
    }
}
