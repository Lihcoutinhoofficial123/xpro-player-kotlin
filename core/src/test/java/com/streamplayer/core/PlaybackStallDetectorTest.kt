package com.streamplayer.core

import com.streamplayer.core.PlaybackStallDetector.StallKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Vigia de congelamento v2.9: detector por DELTA. A sequência da virada de
 * janela do HLS (posição pula pra trás a cada segmento que expira) NÃO pode
 * acusar — era o falso congelamento do Ao Vivo 4K na v2.8.
 */
class PlaybackStallDetectorTest {
    private var nowMs: Long = 0
    private val detector = PlaybackStallDetector { nowMs }

    private fun tick(
        positionSec: Long,
        playWhenReady: Boolean = true,
        ready: Boolean = true,
        buffering: Boolean = false,
        foreground: Boolean = true,
        firstFrameRendered: Boolean = true,
        hasVideoTrack: Boolean? = true,
    ): StallKind? =
        detector.tick(
            positionMs = positionSec * 1000,
            playWhenReady = playWhenReady,
            ready = ready,
            buffering = buffering,
            foreground = foreground,
            firstFrameRendered = firstFrameRendered,
            hasVideoTrack = hasVideoTrack,
        )

    /** Avança o relógio falso em passos de 1s, tocando a posição dada a cada segundo. */
    private fun playSeconds(positionsSec: List<Long>): List<StallKind?> =
        positionsSec.map { pos ->
            nowMs += 1000
            tick(pos)
        }

    @Test
    fun `v2_9 - virada de janela HLS 40-43-33-43 nao acusa congelamento`() {
        detector.reset(40_000)
        // Segmento de 10s expira: 43 → 33 (janela deslizou), segue tocando
        // 33→43, expira de novo… Com o pico antigo, 43 só era repassado
        // 10s depois do pico — acusava aos 6s com o vídeo andando.
        val positions = (41L..43L) + (33L..43L) + (33L..43L) + (33L..43L)
        val results = playSeconds(positions.toList())
        assertEquals(List(positions.count()) { null }, results)
    }

    @Test
    fun `v2_9 - posicao fixa acusa depois do limiar e so uma vez`() {
        detector.reset(40_000)
        val results = playSeconds(List(10) { 40L })
        // 6s de tolerância; acusa no 7º segundo parado; depois não repete.
        assertEquals(List(6) { null } + listOf(StallKind.FROZEN) + List(3) { null }, results)
    }

    @Test
    fun `v2_9 - posicao volta a andar rearma o vigia`() {
        detector.reset(40_000)
        playSeconds(List(8) { 40L }) // acusa FROZEN
        playSeconds(listOf(41, 42, 43)) // andou: rearma
        val results = playSeconds(List(8) { 43L })
        assertEquals(List(6) { null } + listOf(StallKind.FROZEN, null), results)
    }

    @Test
    fun `v2_9 - segundo plano nao acusa e o tempo fora nao conta na volta`() {
        detector.reset(40_000)
        repeat(30) {
            nowMs += 1000
            assertNull(tick(40, foreground = false))
        }
        // Voltou: posição ainda parada, mas a conta começa da volta.
        val results = playSeconds(List(6) { 40L })
        assertEquals(List(6) { null }, results)
        nowMs += 1000
        assertEquals(StallKind.FROZEN, tick(40))
    }

    @Test
    fun `v2_9 - carencia pos-troca de activity nao acusa`() {
        detector.reset(40_000)
        playSeconds(listOf(41, 42))
        detector.noteSurfaceTransition() // entrou na tela cheia
        val duringGrace = playSeconds(List(5) { 42L })
        assertEquals(List(5) { null }, duringGrace)
        // Carência acabou e a posição segue parada: acusa após o limiar
        // contado do fim da carência, não da troca.
        val after = playSeconds(List(7) { 42L })
        assertEquals(List(5) { null } + listOf(StallKind.FROZEN, null), after)
    }

    @Test
    fun `v2_9 - pausado nao acusa`() {
        detector.reset(40_000)
        repeat(20) {
            nowMs += 1000
            assertNull(tick(40, playWhenReady = false))
        }
    }

    @Test
    fun `v2_9 - buffering sem andar acusa no limiar maior`() {
        detector.reset(0)
        val results =
            (1..14).map {
                nowMs += 1000
                tick(0, ready = false, buffering = true, firstFrameRendered = false)
            }
        assertEquals(List(12) { null } + listOf(StallKind.BUFFERING, null), results)
    }

    @Test
    fun `v2_9 - sem primeiro frame acusa mesmo com posicao andando - radio nao`() {
        detector.reset(0)
        // Áudio andando, vídeo nunca renderizou: acusa sem-primeiro-frame.
        val results =
            (1L..8L).map { pos ->
                nowMs += 1000
                tick(pos, firstFrameRendered = false)
            }
        assertEquals(List(6) { null } + listOf(StallKind.NO_FIRST_FRAME, null), results)

        // Rádio (sem trilha de vídeo): nunca acusa sem-primeiro-frame.
        val radio = PlaybackStallDetector { nowMs }
        radio.reset(0)
        repeat(20) { second ->
            nowMs += 1000
            assertNull(
                radio.tick(
                    positionMs = (second + 1) * 1000L,
                    playWhenReady = true,
                    ready = true,
                    buffering = false,
                    foreground = true,
                    firstFrameRendered = false,
                    hasVideoTrack = false,
                ),
            )
        }
    }

    @Test
    fun `v2_9 - seek pra tras rebaseia e nao acusa`() {
        detector.reset(3_600_000)
        playSeconds(listOf(3601, 3602))
        // Usuário voltou 10 min: posição cai, segue tocando dali.
        val results = playSeconds((3000L..3010L).toList())
        assertEquals(List(11) { null }, results)
    }
}
