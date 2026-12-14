package com.streamplayer.app.drawgate

import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.home.HomeScreen
import com.streamplayer.app.feature.live.LiveScreen
import com.streamplayer.app.feature.movies.MoviesScreen
import com.streamplayer.app.feature.series.SeriesScreen
import com.streamplayer.app.ui.NowPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * PORTÃO PERMANENTE — LISTA REAL DO WILLIAN (v2.5).
 *
 * Entra com a lista real (segredos do CI: XTREAM_TEST_HOST/USER/PASS,
 * passados como argumentos de instrumentação), abre a Home com o
 * catálogo REAL dele, navega Ao Vivo/Filmes/Séries e abre o player,
 * medindo o maior buraco do heartbeat da main thread — o travamento
 * da v2.4 no aparelho (Home sem responder >5s) tem que ser impossível
 * aqui antes de qualquer APK sair.
 *
 * SEGURANÇA: host/usuário/senha NUNCA são impressos, nem títulos do
 * catálogo — só contagens e tempos. Sem os argumentos (execução
 * local), o teste é pulado. O workflow só roda em push na main de
 * repositório privado: segredo não chega em PR/fork.
 */
class RealListAvdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun listaRealAbreHomeSemTravar() {
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("xtreamHost").orEmpty()
        val user = args.getString("xtreamUser").orEmpty()
        val pass = args.getString("xtreamPass").orEmpty()
        assumeTrue(
            "sem credenciais de teste (segredos do CI) — pulando lista real",
            host.isNotBlank() && user.isNotBlank() && pass.isNotBlank(),
        )

        val harness = DrawGateHarness()
        val session =
            runBlocking { harness.app.catalog.authenticate(host, user, pass) }
                .getOrElse { erro ->
                    // Servidor da lista FORA DO AR (2026-12-11: UnknownHost
                    // o dia todo, confirmado no aparelho) não é defeito do
                    // app e não pode travar o APK — pula com aviso claro,
                    // igual ao job de prints separado. Autenticação
                    // RECUSADA pelo servidor continua reprovando.
                    val redeFora =
                        generateSequence(erro) { it.cause }.any {
                            it is java.net.UnknownHostException ||
                                it is java.net.ConnectException ||
                                it is java.net.SocketTimeoutException ||
                                // Servidor bloqueia IP de datacenter do
                                // GitHub (403/404/5xx provados em
                                // 2026-12-11) — inacessível, não é
                                // defeito do app (recusa Xtream volta auth=0, não HTTP).
                                it is retrofit2.HttpException
                        }
                    assumeTrue(
                        "servidor da lista real inacessível (${erro.javaClass.simpleName}) — pulando",
                        !redeFora,
                    )
                    throw AssertionError("autenticação na lista real falhou: ${erro.javaClass.simpleName}")
                }
        injectSession(harness, session)

        // Heartbeat na main durante TODA a abertura (carga + Home +
        // navegação + player).
        val beats = CopyOnWriteArrayList<Long>()
        val handler = Handler(Looper.getMainLooper())
        val beat =
            object : Runnable {
                override fun run() {
                    beats += System.currentTimeMillis()
                    handler.postDelayed(this, HEARTBEAT_MS)
                }
            }
        handler.post(beat)
        try {
            val loadStart = System.currentTimeMillis()
            harness.catalogVm.loadLive(session)
            harness.catalogVm.loadMovies(session)
            harness.catalogVm.loadSeries(session)
            waitCatalog(harness)
            val loadMs = System.currentTimeMillis() - loadStart
            println(
                "LISTA-REAL catalogo: ${harness.catalogVm.live.value.items.size} canais, " +
                    "${harness.catalogVm.movies.value.items.size} filmes, " +
                    "${harness.catalogVm.series.value.items.size} series em ${loadMs}ms",
            )

            val screen = androidx.compose.runtime.mutableStateOf("home")
            composeRule.setContent {
                XProTheme {
                    when (screen.value) {
                        "live" -> LiveScreen(harness.appVm, harness.catalogVm, harness.playerVm)
                        "movies" -> MoviesScreen(harness.appVm, harness.catalogVm)
                        "series" -> SeriesScreen(harness.appVm, harness.catalogVm)
                        else -> HomeScreen(harness.appVm, harness.catalogVm, harness.playerVm, harness.sportsVm)
                    }
                }
            }
            composeRule.waitForIdle()
            Thread.sleep(SETTLE_MS)
            // Reemissão cache → rede: listas novas recalculam as fileiras.
            val moviesNow = harness.catalogVm.movies.value
            harness.catalogVm.movies.value = moviesNow.copy(items = moviesNow.items.toList())
            val seriesNow = harness.catalogVm.series.value
            harness.catalogVm.series.value = seriesNow.copy(items = seriesNow.items.toList())
            composeRule.waitForIdle()
            Thread.sleep(SETTLE_MS)

            screen.value = "live"
            composeRule.waitForIdle()
            Thread.sleep(SETTLE_MS)
            screen.value = "movies"
            composeRule.waitForIdle()
            Thread.sleep(SETTLE_MS)
            screen.value = "series"
            composeRule.waitForIdle()
            Thread.sleep(SETTLE_MS)

            // Player com canal real (sem afirmar reprodução no emulador:
            // codec/rede do runner variam — o portão é não travar/crashar).
            val liveItems = harness.catalogVm.live.value.items
            val channel = liveItems.firstOrNull()
            assertTrue("lista real sem canais ao vivo", channel != null)
            val url = harness.catalogVm.livePlayUrl(session, channel!!)
            assertTrue("URL de reprodução do canal vazia", url.isNotBlank())
            harness.playerVm.play(
                NowPlaying(
                    url = url,
                    title = "canal de teste",
                    kind = "live",
                    itemId = channel.streamId.toString(),
                    accountKey = channel.accountKey,
                    originalId = channel.sourceId.toString(),
                ),
            )
            Thread.sleep(PLAYER_SETTLE_MS)
            val playerState = harness.playerVm.state.value
            println(
                "LISTA-REAL player: tocando=${playerState.isPlaying} pos=${playerState.positionMs} " +
                    "erro=${playerState.errorCode}",
            )
            // Erro do aparelho v2.5 nunca mais: buffer compartilhado.
            assertTrue(
                "player com ERROR_CODE_FAILED_RUNTIME_CHECK na lista real",
                playerState.errorCode?.contains("FAILED_RUNTIME_CHECK") != true,
            )
            harness.playerVm.stopAndClear()
        } finally {
            handler.removeCallbacks(beat)
        }

        val maxGap = beats.zipWithNext { a, b -> b - a }.maxOrNull() ?: 0L
        println("LISTA-REAL: ${beats.size} batidas, maior buraco da main = ${maxGap}ms")
        assertTrue(
            "main thread bloqueada por ${maxGap}ms com a lista real (limite ${MAX_GAP_MS}ms)",
            maxGap < MAX_GAP_MS,
        )
    }

    private fun waitCatalog(harness: DrawGateHarness) {
        val deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val live = harness.catalogVm.live.value
            val movies = harness.catalogVm.movies.value
            val series = harness.catalogVm.series.value
            if (live.items.isNotEmpty() && movies.items.isNotEmpty() && series.items.isNotEmpty()) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError(
            "catálogo real não carregou em ${LOAD_TIMEOUT_MS}ms " +
                "(canais=${harness.catalogVm.live.value.items.size}, " +
                "filmes=${harness.catalogVm.movies.value.items.size}, " +
                "series=${harness.catalogVm.series.value.items.size})",
        )
    }

    private fun injectSession(
        harness: DrawGateHarness,
        session: com.streamplayer.app.integrations.Session,
    ) {
        val field = harness.appVm.javaClass.getDeclaredField("sessionState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(harness.appVm) as MutableStateFlow<com.streamplayer.app.integrations.Session?>).value = session
    }

    private companion object {
        const val HEARTBEAT_MS: Long = 50
        const val SETTLE_MS: Long = 3_000
        const val PLAYER_SETTLE_MS: Long = 8_000
        const val POLL_MS: Long = 500
        const val LOAD_TIMEOUT_MS: Long = 240_000
        const val MAX_GAP_MS: Long = 3_000
    }
}
