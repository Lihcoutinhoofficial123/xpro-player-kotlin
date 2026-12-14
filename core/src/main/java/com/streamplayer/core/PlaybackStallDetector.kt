package com.streamplayer.core

/**
 * Vigia de reprodução congelada (v2.9) — máquina de estados PURA, relógio
 * injetado, testável sem Android.
 *
 * CAUSA RAIZ do congelamento falso no Ao Vivo 4K (v2.8, aparelho do Willian):
 * o vigia antigo usava PICO de posição ("posição > maior já vista + 250ms").
 * No HLS ao vivo, `currentPosition` é relativo ao início da JANELA
 * DESLIZANTE: a cada segmento que expira, a posição pula PRA TRÁS pelo
 * tamanho do segmento. Com segmento maior que ~6,25s, a posição tocando
 * normalmente demorava mais de 6s pra repassar o pico antigo — e o vigia
 * acusava "congelado" com o vídeo andando. A recuperação reconstruía em
 * Software (FFmpeg), que não sustenta 4K: o congelamento falso virava real.
 *
 * Detector novo, por DELTA: congelado é a posição ficar parada dentro de
 * ±[POSITION_EPSILON_MS] por mais que o limiar. Queda de posição (virada de
 * janela do HLS ou seek pra trás) REBASEIA a linha de base — nunca acusa.
 * Avanço além do epsilon rearma. Segundo plano de verdade e a carência
 * pós-troca de activity/anexo de superfície NÃO acusam (e rebaseiam, pra o
 * tempo suprimido não contar quando voltar).
 */
class PlaybackStallDetector(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /** Tipo de congelamento acusado num tick (null = nada). */
    enum class StallKind {
        /** Pronto e tocando, mas nenhum frame renderizou (trilha de vídeo existe). */
        NO_FIRST_FRAME,

        /** Posição parada com o player pronto (imagem congelada). */
        FROZEN,

        /** Carregando (buffering) sem a posição andar por tempo demais. */
        BUFFERING,
    }

    companion object {
        /** Variação de posição que ainda conta como "parada" (ms). */
        const val POSITION_EPSILON_MS: Long = 250

        /** Posição parada além disso (pronto/tocando) = congelado. */
        const val FROZEN_THRESHOLD_MS: Long = 6_000

        /** Buffering sem andar além disso = congelado (rede/servidor mortos). */
        const val BUFFERING_THRESHOLD_MS: Long = 12_000

        /** Sem primeiro frame além disso (pronto, com trilha de vídeo) = defeito. */
        const val NO_FIRST_FRAME_THRESHOLD_MS: Long = 6_000

        /** Carência padrão após troca de activity/anexo de superfície. */
        const val TRANSITION_GRACE_MS: Long = 5_000
    }

    private var baselinePositionMs: Long = 0
    private var lastMovementAtMs: Long = 0
    private var loadAtMs: Long = 0
    private var graceUntilMs: Long = 0
    private var frozenReported: Boolean = false
    private var noFrameReported: Boolean = false

    /** Novo conteúdo/recarga/reconstrução: zera linha de base e acusações. */
    fun reset(positionMs: Long) {
        val now = clock()
        baselinePositionMs = positionMs.coerceAtLeast(0)
        lastMovementAtMs = now
        loadAtMs = now
        frozenReported = false
        noFrameReported = false
    }

    /**
     * Troca de activity (entrar/sair da tela cheia) ou anexo de superfície:
     * durante a carência o detector não acusa — a posição pode ficar parada
     * legitimamente enquanto a saída de vídeo troca de dona.
     */
    fun noteSurfaceTransition(graceMs: Long = TRANSITION_GRACE_MS) {
        graceUntilMs = maxOf(graceUntilMs, clock() + graceMs)
    }

    /** Primeiro frame renderizou: a conta de "sem frame" morre aqui. */
    fun noteFirstFrame(positionMs: Long) {
        noFrameReported = false
        baselinePositionMs = positionMs.coerceAtLeast(0)
        lastMovementAtMs = clock()
    }

    /**
     * Um tick do vigia (1s no app). Devolve o congelamento acusado NESTE
     * tick, ou null. Cada tipo acusa uma vez até a posição voltar a andar
     * (congelado/buffering) ou o conteúdo resetar (sem primeiro frame).
     *
     * [foreground] = app visível de verdade (qualquer activity nossa na
     * frente, incluindo a tela cheia); [firstFrameRendered]/[hasVideoTrack]
     * alimentam só a acusação de sem-primeiro-frame (rádio nunca acusa).
     */
    fun tick(
        positionMs: Long,
        playWhenReady: Boolean,
        ready: Boolean,
        buffering: Boolean,
        foreground: Boolean,
        firstFrameRendered: Boolean,
        hasVideoTrack: Boolean?,
    ): StallKind? {
        val now = clock()
        val position = positionMs.coerceAtLeast(0)
        val suppressed = !foreground || now < graceUntilMs || !playWhenReady
        if (suppressed) {
            // Tempo suprimido não conta: rebaseia pra volta não acusar pelo
            // tempo em que o app estava fora / em troca de tela / pausado.
            rebase(position, now)
            if (!firstFrameRendered) loadAtMs = now
            return null
        }
        val delta = position - baselinePositionMs
        when {
            // Andou de verdade: rearma o vigia de congelado.
            delta > POSITION_EPSILON_MS -> {
                baselinePositionMs = position
                lastMovementAtMs = now
                frozenReported = false
            }
            // Caiu: virada da janela deslizante do HLS ou seek pra trás.
            // NUNCA é congelamento — rebaseia e rearma.
            delta < -POSITION_EPSILON_MS -> {
                baselinePositionMs = position
                lastMovementAtMs = now
                frozenReported = false
            }
        }
        if (!noFrameReported &&
            ready &&
            !firstFrameRendered &&
            hasVideoTrack == true &&
            now - loadAtMs > NO_FIRST_FRAME_THRESHOLD_MS
        ) {
            noFrameReported = true
            return StallKind.NO_FIRST_FRAME
        }
        if (frozenReported) return null
        val stillMs = now - lastMovementAtMs
        return when {
            ready && stillMs > FROZEN_THRESHOLD_MS -> {
                frozenReported = true
                StallKind.FROZEN
            }
            buffering && stillMs > BUFFERING_THRESHOLD_MS -> {
                frozenReported = true
                StallKind.BUFFERING
            }
            else -> null
        }
    }

    private fun rebase(
        positionMs: Long,
        nowMs: Long,
    ) {
        baselinePositionMs = positionMs
        lastMovementAtMs = nowMs
    }
}
