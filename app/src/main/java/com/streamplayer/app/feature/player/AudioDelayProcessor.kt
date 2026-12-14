package com.streamplayer.app.feature.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SINCRONIA DE ÁUDIO: atrasa o áudio em PCM por [delayMs] dentro da cadeia
 * do DefaultAudioSink (setAudioProcessors via [XProRenderersFactory]).
 *
 * v2.7 — CAUSA RAIZ DO FAILED_RUNTIME_CHECK ("The source buffer is this
 * buffer", Edge 50 Fusion, v2.5 E v2.6): a implementação anterior estendia
 * BaseAudioProcessor, cujo replaceOutputBuffer REAPROVEITA um único buffer
 * interno de saída. Na cadeia real do aparelho (FFmpeg AAC + reconfiguração
 * de formato do sink), esse mesmo objeto volta como ENTRADA do processador;
 * a guarda da v2.6 (comparar com a última saída registrada em getOutput)
 * não cobria todos os caminhos — getOutput pode ser drenado/chamado vazio,
 * queueInput pode vir duas vezes antes do getOutput, e o buffer interno
 * pode ser trocado por um maior — e output.put(input) lançava a exceção.
 *
 * Correção estrutural (não outra guarda): NÃO usar BaseAudioProcessor nem
 * reaproveitar buffer algum.
 * - A entrada é sempre copiada primeiro pra um snapshot (ByteArray), sem
 *   tocar na posição dela além de consumi-la no fim.
 * - A saída é um ByteBuffer NOVO a cada queueInput, distinto de qualquer
 *   entrada possível — put() de um buffer nele mesmo é impossível por
 *   construção, em qualquer ordem de chamadas da cadeia.
 * - getOutput entrega a saída uma única vez e volta pro buffer vazio
 *   compartilhado (nunca escrito).
 *
 * Limites honestos: só atrasa (0..[MAX_DELAY_MS]); trocar o atraso vale no
 * próximo flush; passthrough codificado não passa por PCM (formato não-PCM
 * fica inativo e passa direto).
 */
class AudioDelayProcessor : AudioProcessor {
    companion object {
        const val MAX_DELAY_MS: Long = 2_000
        private const val MS_PER_SECOND: Long = 1_000
        private val EMPTY: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }

    /** Atraso pedido pela UI (ms). Mudar vale no próximo flush/reinício da fila. */
    @Volatile
    var delayMs: Long = 0
        set(value) {
            field = value.coerceIn(0, MAX_DELAY_MS)
        }

    private var inputFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var bytesPerSecond: Int = 0
    private var silenceBytesLeft: Int = 0
    private var outputBuffer: ByteBuffer = EMPTY
    private var inputEnded: Boolean = false

    // Scratch reutilizável do snapshot (v2.8): alocar ByteArray a cada bloco
    // de áudio gerava GC contínuo durante a reprodução. A SAÍDA continua
    // sendo um buffer novo a cada queueInput (a correção da v2.7).
    private var scratch: ByteArray = ByteArray(0)

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        inputFormat = inputAudioFormat
        bytesPerSecond =
            if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_8BIT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
                inputAudioFormat.encoding == C.ENCODING_PCM_32BIT
            ) {
                inputAudioFormat.sampleRate * inputAudioFormat.bytesPerFrame
            } else {
                0
            }
        return inputAudioFormat
    }

    // Ativo sempre que o formato é PCM conhecido (mesmo com atraso 0): se
    // ficasse inativo, a cadeia o excluiria na configuração e mudar o
    // atraso no meio do filme não teria efeito.
    override fun isActive(): Boolean = bytesPerSecond > 0

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Snapshot ANTES de qualquer escrita: mesmo que a entrada seja uma
        // saída anterior nossa (reconfiguração da cadeia), os dados já
        // estão copiados e nenhum put() toca o buffer de origem.
        val snapshotSize = inputBuffer.remaining()
        if (scratch.size < snapshotSize) scratch = ByteArray(snapshotSize)
        inputBuffer.duplicate().get(scratch, 0, snapshotSize)
        // Consome a entrada: o contrato da cadeia espera position == limit.
        inputBuffer.position(inputBuffer.limit())

        val silence = silenceBytesLeft
        silenceBytesLeft = 0
        // Saída anterior ainda não drenada pela cadeia: preserva os bytes
        // dela na frente (queueInput duas vezes sem getOutput não perde áudio).
        val pending = ByteArray(outputBuffer.remaining())
        outputBuffer.duplicate().get(pending)
        // Saída sempre NOVA: nunca é o buffer de entrada, nunca é uma
        // saída anterior ainda nas mãos da cadeia.
        val output =
            ByteBuffer
                .allocateDirect(pending.size + silence + snapshotSize)
                .order(ByteOrder.nativeOrder())
        output.put(pending)
        repeat(silence) { output.put(0) }
        output.put(scratch, 0, snapshotSize)
        output.flip()
        outputBuffer = output
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val output = outputBuffer
        outputBuffer = EMPTY
        return output
    }

    override fun isEnded(): Boolean = inputEnded && !outputBuffer.hasRemaining()

    override fun flush() {
        outputBuffer = EMPTY
        inputEnded = false
        silenceBytesLeft = (bytesPerSecond * delayMs / MS_PER_SECOND).toInt()
        val frameSize = inputFormat.bytesPerFrame.coerceAtLeast(1)
        silenceBytesLeft -= silenceBytesLeft % frameSize
    }

    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        bytesPerSecond = 0
        silenceBytesLeft = 0
    }
}
