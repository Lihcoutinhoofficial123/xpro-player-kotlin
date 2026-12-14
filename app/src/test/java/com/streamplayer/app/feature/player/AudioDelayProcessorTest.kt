package com.streamplayer.app.feature.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reprodução do erro do aparelho (v2.5 E v2.6, Edge 50 Fusion, Android 16,
 * log de 2026-12-11 11:34): ERROR_CODE_FAILED_RUNTIME_CHECK —
 * IllegalArgumentException "The source buffer is this buffer", áudio
 * FFmpeg AAC, HLS ao vivo (~22-30s) e MP4 (posição 0).
 *
 * A v2.6 tentou uma guarda por identidade da última saída e o aparelho
 * provou que não basta. A v2.7 não reaproveita buffer nenhum: snapshot da
 * entrada + saída nova a cada queueInput. Estes testes exercitam TODAS as
 * ordens de chamada que a cadeia do DefaultAudioSink pode fazer —
 * reenfileirar a própria saída, drenar getOutput vazio, queueInput duas
 * vezes sem drenar, saída consumida reenfileirada, flush/reset no meio —
 * nenhuma pode lançar nem corromper os dados.
 */
class AudioDelayProcessorTest {
    private fun processor(delayMs: Long = 0): AudioDelayProcessor {
        val p = AudioDelayProcessor()
        p.delayMs = delayMs
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        return p
    }

    private fun pcm(
        bytes: Int,
        value: Byte,
    ): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        repeat(bytes) { buffer.put(value) }
        buffer.flip()
        return buffer
    }

    @Test
    fun saidaReenfileiradaNelaMesmaNaoLancaEPreservaDados() {
        val p = processor()
        p.queueInput(pcm(4_096, 7))
        val output = p.getOutput()
        assertEquals(4_096, output.remaining())
        p.queueInput(output)
        val again = p.getOutput()
        assertEquals(4_096, again.remaining())
        assertEquals(7, again.get(0).toInt())
        assertEquals(7, again.get(4_095).toInt())
        // Saída nova a cada vez: nunca o mesmo objeto da entrada.
        assertNotSame(output, again)
    }

    @Test
    fun reenfileirarDepoisDeDrenarGetOutputVazioNaoLanca() {
        // Caminho que a guarda da v2.6 não cobria: a cadeia drena a saída,
        // chama getOutput de novo (vazio) e só depois reenfileira o buffer.
        val p = processor()
        p.queueInput(pcm(2_048, 4))
        val output = p.getOutput()
        assertEquals(0, p.getOutput().remaining())
        assertEquals(0, p.getOutput().remaining())
        p.queueInput(output)
        val again = p.getOutput()
        assertEquals(2_048, again.remaining())
        assertEquals(4, again.get(0).toInt())
    }

    @Test
    fun queueInputDuasVezesSemDrenarNaoPerdeNemLanca() {
        val p = processor()
        p.queueInput(pcm(1_024, 3))
        p.queueInput(pcm(1_024, 5))
        val output = p.getOutput()
        assertEquals(2_048, output.remaining())
        assertEquals(3, output.get(0).toInt())
        assertEquals(5, output.get(1_024).toInt())
    }

    @Test
    fun saidaConsumidaReenfileiradaNaoLanca() {
        val p = processor()
        p.queueInput(pcm(4_096, 8))
        val output = p.getOutput()
        // Sink escreveu tudo (posição no limite) e o buffer volta vazio.
        output.position(output.limit())
        p.queueInput(output)
        assertEquals(0, p.getOutput().remaining())
        // E o fluxo continua normal depois.
        p.queueInput(pcm(512, 6))
        val next = p.getOutput()
        assertEquals(512, next.remaining())
        assertEquals(6, next.get(0).toInt())
    }

    @Test
    fun atrasoInsereSilencioUmaVezSoMesmoComReenfileiramento() {
        val p = processor(delayMs = 100)
        // 100ms a 48kHz estéreo 16bit = 19.200 bytes de silêncio.
        p.queueInput(pcm(4_096, 9))
        val output = p.getOutput()
        assertEquals(19_200 + 4_096, output.remaining())
        p.queueInput(output)
        val again = p.getOutput()
        assertEquals(19_200 + 4_096, again.remaining())
        assertEquals(0, again.get(0).toInt())
        assertEquals(9, again.get(19_200).toInt())
    }

    @Test
    fun fluxoLongoComReconfiguracoesNaoLanca() {
        // Simula HLS ao vivo: muitos blocos, com a saída voltando como
        // entrada de tempos em tempos (reconfiguração de formato).
        val p = processor()
        repeat(500) { i ->
            p.queueInput(pcm(4_096, (i % 100).toByte()))
            val output = p.getOutput()
            assertEquals(4_096, output.remaining())
            if (i % 37 == 0) {
                p.queueInput(output)
                assertEquals(4_096, p.getOutput().remaining())
            }
            if (i % 101 == 0) p.flush()
        }
    }

    @Test
    fun flushEResetNoMeioNaoLancam() {
        val p = processor(delayMs = 50)
        p.queueInput(pcm(2_048, 2))
        p.flush()
        assertEquals(0, p.getOutput().remaining())
        p.queueInput(pcm(2_048, 2))
        val output = p.getOutput()
        // Silêncio do atraso recolocado após o flush: 50ms = 9.600 bytes.
        assertEquals(9_600 + 2_048, output.remaining())
        p.reset()
        assertFalse(p.isActive())
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        assertTrue(p.isActive())
        p.queueInput(pcm(1_024, 1))
        assertTrue(p.getOutput().remaining() > 0)
    }

    @Test
    fun fimDeStreamMarcaEndedSoDepoisDeDrenar() {
        val p = processor()
        p.queueInput(pcm(1_024, 3))
        p.queueEndOfStream()
        assertFalse(p.isEnded())
        p.getOutput()
        assertTrue(p.isEnded())
    }

    @Test
    fun formatoNaoPcmFicaInativo() {
        val p = AudioDelayProcessor()
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_AC3))
        assertFalse(p.isActive())
    }
}
