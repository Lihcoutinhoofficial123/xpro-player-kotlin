package com.streamplayer.app.feature.player

import android.content.Context
import android.os.Handler
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.streamplayer.app.integrations.DecoderMode

/**
 * Fábrica de renderers com a GARANTIA DE ÁUDIO do Willian: "não tem esse
 * negócio de não pegar áudio porque o reprodutor não pega".
 *
 * O reprodutor web do app atual não tocava AC3/EAC3/DTS (filme mudo). Aqui:
 * - ÁUDIO: o decoder FFmpeg (software) vai NA FRENTE da fila em Automático e
 *   Software — AC3, EAC3, DTS e afins decodificam sempre, sem depender do
 *   decoder de hardware do aparelho (que muitas vezes nem existe pra DTS, ou
 *   aceita o formato e entrega silêncio). Áudio em software custa pouco.
 * - VÍDEO: hardware primeiro no Automático (fluidez/bateria); FFmpeg entra
 *   quando o hardware não decodifica. Software = FFmpeg primeiro nos dois.
 * - Hardware (escolha manual do usuário): só decoders do aparelho.
 * Fallback de decoder ligado + recuperação automática no PlayerController
 * (erro de decoder → reconstrói em Software uma vez) fecham a garantia:
 * nunca filme mudo sem tentar o outro caminho.
 */
class XProRenderersFactory(
    context: Context,
    private val decoderMode: DecoderMode,
    // Sincronia de áudio (v2.3): o MESMO processador atravessa as
    // reconstruções do motor — o atraso ajustado não se perde na recuperação.
    private val audioDelayProcessor: AudioDelayProcessor = AudioDelayProcessor(),
) : DefaultRenderersFactory(context) {
    init {
        setExtensionRendererMode(
            when (decoderMode) {
                DecoderMode.AUTO -> EXTENSION_RENDERER_MODE_ON
                DecoderMode.HARDWARE -> EXTENSION_RENDERER_MODE_OFF
                DecoderMode.SOFTWARE -> EXTENSION_RENDERER_MODE_PREFER
            },
        )
        setEnableDecoderFallback(true)
    }

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        super.buildAudioRenderers(
            context,
            extensionRendererMode,
            mediaCodecSelector,
            enableDecoderFallback,
            audioSink,
            eventHandler,
            eventListener,
            out,
        )
        if (decoderMode == DecoderMode.HARDWARE) return
        // FFmpeg de áudio na frente: AC3/EAC3/DTS sempre decodificam.
        val ffmpegIndex = out.indexOfFirst { it is FfmpegAudioRenderer }
        if (ffmpegIndex > 0) {
            out.add(0, out.removeAt(ffmpegIndex))
        }
    }

    /**
     * Sink de áudio com o processador de atraso (sincronia) na cadeia PCM —
     * caminho suportado do Media3 1.8. O resto é o padrão da fábrica
     * (float/playback params conforme o aparelho).
     */
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink =
        DefaultAudioSink
            .Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(audioDelayProcessor))
            .build()
}
