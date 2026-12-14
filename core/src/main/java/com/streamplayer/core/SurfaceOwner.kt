package com.streamplayer.core

/**
 * DONO ÚNICO da superfície de vídeo (correção da v2.2).
 *
 * O ExoPlayer tem UMA saída de vídeo: vale a última superfície anexada.
 * Na v2/v2.1, o player pequeno do detalhe e a tela cheia ficavam vivos ao
 * mesmo tempo disputando o mesmo motor, e o protocolo de re-anexo mandava o
 * token em broadcast pra TODAS as superfícies — inclusive a escondida, na
 * Activity parada. Resultado provado no código: a tela cheia perdia o vídeo
 * pro player pequeno invisível (frame congelado + som tocando) e nunca se
 * recuperava; na saída, a corrida inversa deixava o pequeno preto.
 *
 * A regra agora é arbitragem com dono único:
 * - [bind] marca o novo dono e devolve o dono anterior (que deve ser
 *   desanexado ANTES de o novo anexar). Quem não é dono não anexa.
 * - [unbind] só limpa a saída se quem pede É o dono atual — uma superfície
 *   velha sendo destruída nunca apaga o vídeo de quem já assumiu.
 *
 * Lógica pura (ids opacos), testada no :core; o PlayerHolder aplica nas views.
 */
class SurfaceOwner {
    private var currentOwner: Int? = null

    /** Dono atual da saída de vídeo, ou null se ninguém está anexado. */
    fun owner(): Int? = currentOwner

    /**
     * [id] assume a saída de vídeo. Devolve o dono anterior (≠ [id]) que
     * precisa ser desanexado primeiro, ou null se não havia outro dono.
     */
    fun bind(id: Int): Int? {
        val previous = currentOwner
        currentOwner = id
        return if (previous != null && previous != id) previous else null
    }

    /**
     * [id] está saindo. Devolve true se ele era o dono (a saída deve ser
     * limpa); false se outro já assumiu (não mexer na saída dele).
     */
    fun unbind(id: Int): Boolean {
        if (currentOwner != id) return false
        currentOwner = null
        return true
    }

    /** Esquece o dono sem limpar nada (motor liberado/recriado do zero). */
    fun reset() {
        currentOwner = null
    }
}

/**
 * QUANDO uma superfície pode anexar (correção v2.3 do congelamento ao sair
 * da tela cheia).
 *
 * Ao voltar da PlayerActivity, o player pequeno do detalhe recompunha e
 * chamava bindSurface ANTES de a MainActivity retomar (RESUMED): a superfície
 * ainda inválida roubava a saída de vídeo, o renderer travava (posição
 * congelada, vigia disparando) e a recuperação em Software nascia sem
 * decoder de vídeo. Regra: só anexa com a Activity anfitriã RESUMED; antes
 * disso o pedido fica pendente e é cumprido no ON_RESUME.
 *
 * Pausar NÃO desanexa: em PiP a Activity fica PAUSED e o vídeo tem que
 * continuar na janelinha; quem desanexa é a arbitragem (outro dono assume)
 * ou a própria view saindo da composição.
 */
object SurfaceBindPolicy {
    /** Pode anexar agora? Só superfície ativa E anfitriã retomada. */
    fun shouldAttach(
        active: Boolean,
        hostResumed: Boolean,
    ): Boolean = active && hostResumed

    /** ON_PAUSE/ON_STOP da anfitriã desanexa? Nunca (PiP depende disso). */
    fun shouldDetachOnHostPause(): Boolean = false
}
