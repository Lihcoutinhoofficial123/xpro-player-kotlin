package com.streamplayer.app.drawgate

import android.os.Debug
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.home.HomeScreen
import com.streamplayer.app.feature.live.LiveScreen
import com.streamplayer.app.feature.movies.MoviesScreen
import com.streamplayer.app.feature.series.SeriesScreen
import com.streamplayer.app.ui.NowPlaying
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sin

/**
 * USO PROLONGADO no AVD (job soak-avd do CI): o soak fiel que a JVM não
 * prova — processo Android de verdade, PSS real, ExoPlayer decodificando
 * um WAV sintético gerado no próprio teste, navegação repetida entre
 * seções desenhando cada tela e rolando as grades. Números no log
 * (SOAK-AVD ...): PSS início/pico/fim, ciclos, rolagens, abre/fecha do
 * player, tempo total e ciclo mais lento (travamento = ciclo lento/crash).
 */
class SoakAvdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** WAV senoidal de 5s gerado localmente: stream sintético sem rede. */
    private fun syntheticWav(): String {
        val file = File(composeRule.activity.cacheDir, "soak-tom.wav")
        val sampleRate = 44_100
        val seconds = 5
        val dataSize = sampleRate * seconds * 2
        FileOutputStream(file).use { out ->
            fun writeIntLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v shr 8) and 0xFF)
                out.write((v shr 16) and 0xFF)
                out.write((v shr 24) and 0xFF)
            }

            fun writeShortLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v shr 8) and 0xFF)
            }
            out.write("RIFF".toByteArray())
            writeIntLE(36 + dataSize)
            out.write("WAVEfmt ".toByteArray())
            writeIntLE(16)
            writeShortLE(1)
            writeShortLE(1)
            writeIntLE(sampleRate)
            writeIntLE(sampleRate * 2)
            writeShortLE(2)
            writeShortLE(16)
            out.write("data".toByteArray())
            writeIntLE(dataSize)
            for (i in 0 until sampleRate * seconds) {
                val sample = (sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 8_000).toInt()
                writeShortLE(sample)
            }
        }
        return "file://" + file.absolutePath
    }

    @Test
    fun usoProlongadoAvd() {
        val h = DrawGateHarness()
        val wavUrl = syntheticWav()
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
        Thread.sleep(500)
        val pssStartKb = Debug.getPss()
        var pssPeakKb = pssStartKb
        val cycles = 60
        var scrolls = 0
        var playerCycles = 0
        var slowestCycleMs = 0L
        val startMs = System.currentTimeMillis()

        repeat(cycles) { cycle ->
            val cycleStart = System.currentTimeMillis()
            screen = cycle
            composeRule.waitForIdle()
            runCatching {
                composeRule.onRoot().performTouchInput { swipeUp() }
                scrolls++
            }
            composeRule.waitForIdle()
            composeRule.onRoot().captureToImage()
            if (cycle % 3 == 0) {
                h.playerVm.play(
                    NowPlaying(url = wavUrl, title = "Tom de teste", kind = "live", itemId = "soak"),
                )
                Thread.sleep(700)
                h.playerVm.stopAndClear()
                playerCycles++
            }
            val cycleMs = System.currentTimeMillis() - cycleStart
            if (cycleMs > slowestCycleMs) slowestCycleMs = cycleMs
            val pss = Debug.getPss()
            if (pss > pssPeakKb) pssPeakKb = pss
        }

        System.gc()
        Thread.sleep(500)
        val pssEndKb = Debug.getPss()
        val totalMs = System.currentTimeMillis() - startMs
        println(
            "SOAK-AVD ciclos=$cycles rolagens=$scrolls playerAbreFecha=$playerCycles " +
                "tempoTotalMs=$totalMs cicloMaisLentoMs=$slowestCycleMs " +
                "pssInicioMb=${pssStartKb / 1024} pssPicoMb=${pssPeakKb / 1024} " +
                "pssFimMb=${pssEndKb / 1024} crescimentoMb=${(pssEndKb - pssStartKb) / 1024}",
        )
        assertTrue(
            "PSS cresceu ${(pssEndKb - pssStartKb) / 1024}MB após $cycles ciclos (possível vazamento)",
            pssEndKb - pssStartKb < 150 * 1024,
        )
    }
}
