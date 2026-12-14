package com.streamplayer.app.drawgate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.github.takahirom.roborazzi.captureRoboImage
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.home.HomeScreen
import com.streamplayer.app.feature.live.LiveScreen
import com.streamplayer.app.feature.movies.MoviesScreen
import com.streamplayer.app.feature.series.SeriesScreen
import com.streamplayer.app.ui.NowPlaying
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * USO PROLONGADO na JVM (ordem do Willian, 2026-12-10: provar que depois de
 * um tempo de uso não degrada — memória/travamento — igual ao erro da Roku).
 *
 * O que este teste mede de verdade: ciclos repetidos de navegação entre
 * seções desenhando cada tela (captureToImage), rolagem das grades/Home
 * carregando capas, abertura/fechamento do player (play/stopAndClear no
 * ViewModel real) e o heap da JVM antes/depois/pico. Números impressos no
 * log do teste (SOAK ...).
 *
 * Limite honesto: heap da JVM de teste ≠ memória do processo no aparelho, e
 * o ExoPlayer aqui não decodifica vídeo de verdade (sem codec/GPU na JVM).
 * O soak fiel de processo+player é o job de AVD no CI
 * (.github/workflows/build-apk.yml, job soak-avd) com o APK instalado.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land")
class SoakTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun usedHeapMb(): Double {
        val runtime = Runtime.getRuntime()
        return (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576.0
    }

    @Test
    @Suppress("ExplicitGarbageCollectionCall") // soak mede heap: GC explícito é a medição
    fun usoProlongadoNavegacaoRolagemPlayer() {
        val h = DrawGateHarness()
        var screen by mutableIntStateOf(0)
        composeRule.setContent {
            XProTheme {
                when (screen % 4) {
                    0 -> HomeScreen(h.appVm, h.catalogVm, h.playerVm, h.sportsVm)
                    1 -> LiveScreen(h.appVm, h.catalogVm, h.playerVm)
                    2 -> MoviesScreen(h.appVm, h.catalogVm)
                    else -> SeriesScreen(h.appVm, h.catalogVm)
                }
            }
        }
        composeRule.waitForIdle()
        h.seedFlows()
        composeRule.waitForIdle()

        System.gc()
        val heapStart = usedHeapMb()
        var heapPeak = heapStart
        val cycles = 40
        var scrolls = 0
        var playerCycles = 0
        val startMs = System.currentTimeMillis()
        var slowestCycleMs = 0L

        repeat(cycles) { cycle ->
            val cycleStart = System.currentTimeMillis()
            screen = cycle
            composeRule.waitForIdle()
            // Rola a tela atual (grades/Home carregando capas) e desenha.
            runCatching {
                composeRule.onRoot().performTouchInput { swipeUp() }
                scrolls++
            }
            composeRule.waitForIdle()
            composeRule.onRoot().captureRoboImage(java.io.File.createTempFile("soak", ".png"))
            // Abre e fecha o player a cada 4 ciclos (motor real do ViewModel).
            if (cycle % 4 == 0) {
                h.playerVm.play(
                    NowPlaying(
                        url = "http://127.0.0.1:9/canal$cycle.m3u8",
                        title = "Canal de Teste $cycle",
                        kind = "live",
                        itemId = (1000 + cycle).toString(),
                    ),
                )
                composeRule.waitForIdle()
                h.playerVm.stopAndClear()
                playerCycles++
            }
            val cycleMs = System.currentTimeMillis() - cycleStart
            if (cycleMs > slowestCycleMs) slowestCycleMs = cycleMs
            val heap = usedHeapMb()
            if (heap > heapPeak) heapPeak = heap
        }

        System.gc()
        val heapEnd = usedHeapMb()
        val totalMs = System.currentTimeMillis() - startMs
        println(
            "SOAK ciclos=$cycles rolagens=$scrolls playerAbreFecha=$playerCycles " +
                "tempoTotalMs=$totalMs cicloMaisLentoMs=$slowestCycleMs " +
                "heapInicioMb=${"%.1f".format(heapStart)} heapPicoMb=${"%.1f".format(heapPeak)} " +
                "heapFimMb=${"%.1f".format(heapEnd)} crescimentoMb=${"%.1f".format(heapEnd - heapStart)}",
        )
        // Degradação = heap que só cresce e não volta depois do GC.
        // Margem larga de propósito: o número impresso é a prova; o assert
        // só reprova vazamento grosseiro, não ruído de GC.
        assertTrue(
            "heap cresceu ${heapEnd - heapStart}MB após $cycles ciclos (possível vazamento)",
            heapEnd - heapStart < 150.0,
        )
    }
}
