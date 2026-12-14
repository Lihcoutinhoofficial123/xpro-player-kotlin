package com.streamplayer.app.drawgate

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.player.PlayerSurface
import com.streamplayer.app.ui.NowPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * PORTÃO v2.6 — PRINTS RODANDO DA LISTA REAL (exigência do Willian):
 * abrir canal ao vivo, filme e série DA LISTA REAL dele no emulador,
 * tocando de verdade (posição avançando, vídeo com resolução, sem
 * erro), e capturar PRINT do frame real de cada um. Sem print
 * rodando, não entrega.
 *
 * Os prints vão pra files/prints do app no emulador; o workflow puxa
 * com adb e sobe como artefato. Títulos/credenciais NUNCA impressos
 * no log — só o tipo e os números de reprodução.
 */
class RealPlaybackPrintsAvdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun canalFilmeESerieDaListaRealTocandoComPrint() {
        val args = InstrumentationRegistry.getArguments()
        val host = args.getString("xtreamHost").orEmpty()
        val user = args.getString("xtreamUser").orEmpty()
        val pass = args.getString("xtreamPass").orEmpty()
        assumeTrue(
            "sem credenciais de teste (segredos do CI) — pulando prints da lista real",
            host.isNotBlank() && user.isNotBlank() && pass.isNotBlank(),
        )

        val harness = DrawGateHarness()
        val session =
            runBlocking { harness.app.catalog.authenticate(host, user, pass) }
                .getOrElse { throw AssertionError("autenticação na lista real falhou: ${it.javaClass.simpleName}") }
        injectSession(harness, session)

        harness.catalogVm.loadLive(session)
        harness.catalogVm.loadMovies(session)
        harness.catalogVm.loadSeries(session)
        waitCatalog(harness)

        // Superfície de vídeo em tela cheia (sem controles/título).
        composeRule.setContent {
            XProTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    PlayerSurface(
                        controller = harness.playerVm.controller,
                        modifier = Modifier.fillMaxSize(),
                        useController = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1) CANAL AO VIVO da lista real.
        val liveOk =
            spread(harness.catalogVm.live.value.items, CANDIDATES).any { channel ->
                val baseUrl = harness.catalogVm.livePlayUrl(session, channel)
                // HLS primeiro; se o servidor recusar (HTTP), MPEG-TS.
                urlVariants(baseUrl).flatMap { listOf(it, it.replace(".m3u8", ".ts")) }.distinct().any { liveUrl ->
                    playAndPrint(
                        harness,
                        NowPlaying(
                            url = liveUrl,
                            title = "canal",
                            kind = "live",
                            itemId = channel.streamId.toString(),
                            accountKey = channel.accountKey,
                            originalId = channel.sourceId.toString(),
                        ),
                        "print-canal-ao-vivo.png",
                    )
                }
            }

        // 2) FILME da lista real.
        val movieOk =
            spread(harness.catalogVm.movies.value.items, CANDIDATES).any { movie ->
                urlVariants(harness.catalogVm.moviePlayUrl(session, movie)).any { movieUrl ->
                    playAndPrint(
                        harness,
                        NowPlaying(
                            url = movieUrl,
                            title = "filme",
                            kind = "movie",
                            itemId = movie.streamId.toString(),
                            accountKey = movie.accountKey,
                            originalId = movie.sourceId.toString(),
                        ),
                        "print-filme.png",
                    )
                }
            }

        // 3) SÉRIE da lista real (primeiro episódio que tocar).
        var seriesOk = false
        for (show in spread(harness.catalogVm.series.value.items, SERIES_CANDIDATES)) {
            if (seriesOk) break
            harness.catalogVm.openSeries(session, show.seriesId.toString())
            val episode = waitFirstEpisode(harness) ?: continue
            seriesOk =
                urlVariants(harness.catalogVm.episodeUrl(session, episode)).any { episodeUrl ->
                    playAndPrint(
                        harness,
                        NowPlaying(
                            url = episodeUrl,
                            title = "serie",
                            kind = "episode",
                            itemId = episode.id,
                            seriesId = show.seriesId.toString(),
                            accountKey = episode.accountKey,
                            originalId = episode.originalId,
                        ),
                        "print-serie.png",
                    )
                }
        }
        harness.playerVm.stopAndClear()
        assertTrue("canal=$liveOk filme=$movieOk serie=$seriesOk tentativas=$attemptLog", liveOk && movieOk && seriesOk)
    }

    /** Candidatos espalhados pela lista (não só os primeiros). */
    private fun <T> spread(
        items: List<T>,
        count: Int,
    ): List<T> {
        if (items.size <= count) return items
        val step = items.size / count
        return (0 until count).map { items[it * step] }
    }

    private val attemptLog = mutableListOf<String>()

    /** Mesmo stream no outro esquema (servidor pode só servir http). */
    private fun urlVariants(url: String): List<String> =
        when {
            url.startsWith("https://") -> listOf(url, "http://" + url.removePrefix("https://"))
            url.startsWith("http://") -> listOf(url, "https://" + url.removePrefix("http://"))
            else -> listOf(url)
        }

    /**
     * Toca e espera reprodução REAL: tocando, posição avançando entre
     * duas leituras, vídeo com resolução e sem erro. Só então captura
     * o print (screenshot do sistema, pega o frame do vídeo) e confere
     * que não é tela preta/carregando (variedade de cores).
     */
    private fun playAndPrint(
        harness: DrawGateHarness,
        item: NowPlaying,
        fileName: String,
    ): Boolean {
        if (item.url.isBlank()) return false
        harness.playerVm.play(item)
        val deadline = System.currentTimeMillis() + PLAY_TIMEOUT_MS
        var lastPosition = -1L
        var advanced = false
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(POLL_MS)
            val state = harness.playerVm.state.value
            if (state.error != null) {
                attemptLog += "${item.kind}: erro ${state.errorCode}"
                return false
            }
            if (state.isPlaying && state.videoWidth > 0) {
                if (lastPosition >= 0 && state.positionMs > lastPosition) {
                    advanced = true
                    break
                }
                lastPosition = state.positionMs
            }
        }
        if (!advanced) {
            val state = harness.playerVm.state.value
            attemptLog +=
                "${item.kind}: não avançou tocando=${state.isPlaying} pos=${state.positionMs} " +
                "video=${state.videoWidth}x${state.videoHeight} erro=${state.errorCode}"
            return false
        }
        // Deixa o frame assentar e captura.
        Thread.sleep(FRAME_SETTLE_MS)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap =
            instrumentation.uiAutomation.takeScreenshot()
                ?: throw AssertionError("screenshot do sistema veio nulo (${item.kind})")
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "prints")
        dir.mkdirs()
        val file = File(dir, fileName)
        FileOutputStream(file).use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        }
        val colors = HashSet<Int>()
        var dark = 0
        var sampled = 0
        var x = 0
        while (x < bitmap.width) {
            var y = 0
            while (y < bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                colors += pixel
                sampled++
                val r = android.graphics.Color.red(pixel)
                val g = android.graphics.Color.green(pixel)
                val b = android.graphics.Color.blue(pixel)
                if (r < 24 && g < 24 && b < 24) dark++
                y += 13
            }
            x += 13
        }
        val state = harness.playerVm.state.value
        println(
            "PRINT ${item.kind}: ${bitmap.width}x${bitmap.height}, ${colors.size} cores, " +
                "escuro=${dark * 100 / sampled}%, pos=${state.positionMs}ms, " +
                "video=${state.videoWidth}x${state.videoHeight}, arquivo=${file.length()} bytes",
        )
        assertTrue("print ${item.kind} parece tela preta/carregando", colors.size >= 40 && dark * 100 / sampled < 92)
        return true
    }

    private fun waitFirstEpisode(harness: DrawGateHarness): com.streamplayer.app.integrations.SeriesInfoResponse.EpisodeDto? {
        val deadline = System.currentTimeMillis() + DETAIL_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val detail = harness.catalogVm.seriesDetail.value
            val episode =
                detail.info
                    ?.episodes
                    ?.values
                    ?.firstOrNull { it.isNotEmpty() }
                    ?.firstOrNull()
            if (episode != null) return episode
            if (!detail.loading && detail.info == null && detail.cachedSeasons == null) return null
            Thread.sleep(POLL_MS)
        }
        return null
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
        throw AssertionError("catálogo real não carregou em ${LOAD_TIMEOUT_MS}ms")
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
        const val CANDIDATES: Int = 16
        const val SERIES_CANDIDATES: Int = 5
        const val POLL_MS: Long = 500
        const val PLAY_TIMEOUT_MS: Long = 60_000
        const val DETAIL_TIMEOUT_MS: Long = 60_000
        const val LOAD_TIMEOUT_MS: Long = 240_000
        const val FRAME_SETTLE_MS: Long = 1_500
    }
}
