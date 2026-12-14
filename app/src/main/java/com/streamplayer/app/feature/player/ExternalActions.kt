package com.streamplayer.app.feature.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/**
 * Botão 📲 Externo do app atual (v41): abre o stream em outro reprodutor do
 * aparelho (escolha do sistema).
 *
 * 📺 Transmitir (v2.3): o caminho principal é o Chromecast de verdade
 * ([CastDeviceDialog] + [CastControlBar], sessão Cast com receiver padrão).
 * [openCastSettings] virou a RESERVA de espelhamento do sistema, pra quando
 * não há Chromecast na rede — nenhum botão morto: se o aparelho não tiver
 * como, avisa.
 */
object ExternalActions {
    /** Abre [url] num reprodutor externo (VLC, MX Player etc.), se houver. */
    fun openExternal(
        context: Context,
        url: String,
        title: String,
    ) {
        if (url.isBlank()) {
            toast(context, "Nada tocando pra abrir no reprodutor externo.")
            return
        }
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(url), "video/*")
                putExtra("title", title)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        val chooser = Intent.createChooser(intent, "Abrir com").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
            .onFailure { toast(context, "Nenhum reprodutor externo encontrado neste aparelho.") }
    }

    /** Abre a tela de transmissão do sistema (escolher a TV pra espelhar). */
    fun openCastSettings(context: Context) {
        val castIntent =
            Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(castIntent) }.isSuccess
        if (!opened) {
            val displayIntent =
                Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val fallback = runCatching { context.startActivity(displayIntent) }.isSuccess
            if (!fallback) {
                toast(context, "Transmitir não está disponível neste aparelho.")
            }
        }
    }

    private fun toast(
        context: Context,
        message: String,
    ) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
