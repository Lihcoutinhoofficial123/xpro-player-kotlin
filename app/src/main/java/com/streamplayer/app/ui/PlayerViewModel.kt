package com.streamplayer.app.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.streamplayer.app.feature.diagnostics.CrashCapture
import com.streamplayer.app.feature.player.PlayerActivity
import com.streamplayer.app.feature.player.PlayerController
import com.streamplayer.app.feature.player.PlayerHolder
import com.streamplayer.app.feature.player.PlayerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** O que está tocando agora (pra retomar, favoritar e mostrar no mini player). */
data class NowPlaying(
    val url: String,
    val title: String,
    // live | movie | episode
    val kind: String,
    val itemId: String,
    val seriesId: String? = null,
    val image: String? = null,
    // v2.3 (duas listas/Stalker/M3U): conta de origem + id original nela.
    val accountKey: String = "",
    val originalId: String = "",
)

/**
 * Player da sessão: UM controlador só (via [PlayerHolder]), compartilhado entre
 * o PLAYER PEQUENO e a TELA CHEIA (Activity própria, igual ao app atual:
 * filme/série/episódio abrem DIRETO nela e o Voltar devolve o detalhe).
 *
 * v2.2: o motor é PREGUIÇOSO de verdade — só nasce no primeiro play. Antes ele
 * nascia na abertura do app (ViewModel eager), contra o que a v2.1 afirmava.
 * Observar [state]/[nowPlaying] não cria motor nenhum.
 */
class PlayerViewModel(
    app: Application,
) : AndroidViewModel(app) {
    /** Motor da sessão — criado só no primeiro uso (play/superfície). */
    val controller: PlayerController by lazy { PlayerHolder.controller(app.applicationContext) }

    /** Estado do player sem criar o motor. */
    val state: StateFlow<PlayerState> = PlayerHolder.playerStateFlow

    val nowPlaying: StateFlow<NowPlaying?> = PlayerHolder.nowPlayingFlow

    /** Liga o salvamento do "continuar assistindo" (a MainActivity injeta o do catálogo). */
    var onProgress: ((NowPlaying, Long, Long) -> Unit)?
        get() = PlayerHolder.onProgress
        set(value) {
            PlayerHolder.onProgress = value
        }

    /**
     * ExoPlayer só aceita acesso na thread principal — qualquer chamador
     * fora dela (callback, serviço, teste) derrubava o app com
     * IllegalStateException (provado pelo soak AVD). Centraliza aqui.
     */
    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            block()
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post(block)
        }
    }

    fun play(
        item: NowPlaying,
        startPositionMs: Long = 0,
    ) = onMain { playOnMain(item, startPositionMs) }

    private fun playOnMain(
        item: NowPlaying,
        startPositionMs: Long,
    ) {
        // Nunca tocar "no escuro": URL vazia (Stalker sem resolver) avisa
        // e não troca o que está tocando por um player morto.
        if (item.url.isBlank()) {
            android.widget.Toast
                .makeText(
                    getApplication<Application>(),
                    "Não consegui abrir este conteúdo nesta lista.",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            return
        }
        CrashCapture.trace("Seleção", "Assistir (${item.kind}): ${item.title}")
        PlayerHolder.nowPlaying = item
        controller.load(item.url, startPositionMs, isLive = item.kind == "live", title = item.title, kind = item.kind)
    }

    /** Abre a tela cheia de verdade (PlayerActivity) sobre a tela atual. */
    fun enterFullscreen(context: Context) {
        if (PlayerHolder.nowPlaying == null) return
        CrashCapture.trace("Seleção", "abrir tela cheia: ${PlayerHolder.nowPlaying?.title ?: ""}")
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    /** Filme/série/episódio: carrega e já abre DIRETO em tela cheia (regra do app atual). */
    fun playFullscreen(
        context: Context,
        item: NowPlaying,
        startPositionMs: Long = 0,
    ) {
        play(item, startPositionMs)
        enterFullscreen(context)
    }

    private val resolvingState = MutableStateFlow(false)

    /** Resolvendo a URL de reprodução (create_link do Stalker)? Pra tela mostrar "conectando…". */
    val resolving: StateFlow<Boolean> = resolvingState

    private val resolveErrorState = MutableStateFlow<String?>(null)

    /** Erro limpo da última resolução de URL (null = nenhum). */
    val resolveError: StateFlow<String?> = resolveErrorState

    /**
     * Toca resolvendo a URL antes quando ela ainda não está pronta
     * (Stalker com create_link). URL já pronta toca NA HORA, sem espera
     * nenhuma no caminho do zap (mira ≤4s do toque ao ar).
     * [resolver] devolve a URL utilizável ou null (erro limpo na tela).
     */
    fun playResolving(
        item: NowPlaying,
        startPositionMs: Long = 0,
        fullscreenContext: Context? = null,
        resolver: suspend () -> String?,
    ) {
        if (item.url.isNotEmpty()) {
            if (fullscreenContext != null) {
                playFullscreen(fullscreenContext, item, startPositionMs)
            } else {
                play(item, startPositionMs)
            }
            return
        }
        resolvingState.value = true
        resolveErrorState.value = null
        viewModelScope.launch {
            val url = runCatching { resolver() }.getOrNull()
            resolvingState.value = false
            if (url.isNullOrEmpty()) {
                resolveErrorState.value =
                    "Não foi possível abrir este conteúdo agora. Confira a lista e tente de novo."
                android.widget.Toast
                    .makeText(
                        getApplication<Application>(),
                        resolveErrorState.value,
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                return@launch
            }
            val ready = item.copy(url = url)
            if (fullscreenContext != null) {
                playFullscreen(fullscreenContext, ready, startPositionMs)
            } else {
                play(ready, startPositionMs)
            }
        }
    }

    fun clearResolveError() {
        resolveErrorState.value = null
    }

    /** "Tentar de novo" do aviso de recuperação esgotada (player pequeno). */
    fun retry() = onMain { PlayerHolder.peek()?.retry() }

    fun pause() {
        CrashCapture.trace("Player", "pausou")
        PlayerHolder.peek()?.pause()
    }

    fun resume() = onMain { PlayerHolder.peek()?.play() }

    fun stopAndClear() =
        onMain {
            CrashCapture.trace("Player", "parou: ${PlayerHolder.nowPlaying?.title ?: ""}")
            PlayerHolder.peek()?.stop()
            PlayerHolder.nowPlaying = null
        }

    override fun onCleared() {
        // Fim da sessão: libera o motor (processo retido com codec travado
        // parecia "o app não abre mais"). Com a tela cheia aberta, não mexe.
        if (!PlayerHolder.fullscreenOpen) {
            PlayerHolder.release()
        }
        super.onCleared()
    }
}
