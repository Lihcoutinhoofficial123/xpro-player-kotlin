package com.streamplayer.app.drawgate

import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.home.HomeScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * PORTÃO PERMANENTE — HOME COM CATÁLOGO GRANDE (v2.5).
 *
 * O aparelho do Willian (Edge 50 Fusion) travou na Home da v2.4 ao
 * abrir: tela sem responder por mais de 5s. Causa: as derivações das
 * fileiras (casamento Top 10 TMDB × catálogo, Para você,
 * Recém-adicionados) rodavam na main thread dentro da composição, e
 * o Top 10 varria filmes+séries pra cada título. O portão de desenho
 * usa catálogo fictício de 30+30 — nunca pegaria isso.
 *
 * Este teste abre a Home com 30 mil filmes + 12 mil séries (nomes no
 * estilo de painel, Top 10 TMDB sem casamento = pior caso), reemite
 * o catálogo como no fluxo real cache → rede, e mede o maior buraco
 * do heartbeat da main thread: a tela tem que continuar respondendo
 * (buraco < 1s; o vigia do app acusa travamento aos 5s).
 */
class HomeBigCatalogAvdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun inicioComCatalogoGrandeNaoTravaAMain() {
        val harness = DrawGateHarness()
        // Aquecimento: primeiro frame frio do emulador (swiftshader,
        // compilação de shaders, Coil) custa segundos independente do
        // catálogo — medido 2,6s de buraco só nisso. O portão mede o
        // efeito do TAMANHO do catálogo, então a Home compõe primeiro
        // com o catálogo pequeno do harness e só depois entra o grande.
        composeRule.setContent {
            XProTheme { HomeScreen(harness.appVm, harness.catalogVm, harness.playerVm, harness.sportsVm) }
        }
        composeRule.waitForIdle()
        Thread.sleep(SETTLE_MS)
        harness.seedBigCatalog()

        // Heartbeat na main: registra o instante de cada batida.
        val beats = CopyOnWriteArrayList<Long>()
        val handler = Handler(Looper.getMainLooper())
        val beat =
            object : Runnable {
                override fun run() {
                    beats += System.currentTimeMillis()
                    handler.postDelayed(this, HEARTBEAT_MS)
                }
            }
        val phases = CopyOnWriteArrayList<Pair<String, Long>>()

        fun mark(name: String) {
            phases += name to System.currentTimeMillis()
        }
        handler.post(beat)
        try {
            mark("catalogo-grande")
            composeRule.waitForIdle()
            Thread.sleep(SETTLE_MS)
            mark("home-idle")
            // Fluxo real de abertura: cache aparece, depois a rede
            // reemite filmes e séries (listas novas) — cada emissão
            // recalcula as fileiras.
            repeat(3) { round ->
                mark("reemissao-$round")
                harness.seedBigCatalog(movieCount = 30_000 + round, seriesCount = 12_000 + round)
                composeRule.waitForIdle()
                Thread.sleep(SETTLE_MS)
            }
            composeRule.waitForIdle()
            mark("fim")
        } finally {
            handler.removeCallbacks(beat)
        }
        // Captura DEPOIS de parar o heartbeat: captureToImage desenha a
        // hierarquia inteira e bloquearia a main por conta do teste.
        val image = composeRule.onRoot().captureToImage()
        assertTrue("Home com catálogo grande: imagem vazia", image.width > 0 && image.height > 0)
        phases.forEach { (name, at) -> println("HOME-CATALOGO-GRANDE fase $name em ${at - phases.first().second}ms") }

        val gaps = beats.zipWithNext { a, b -> b - a }
        val maxGap = gaps.maxOrNull() ?: 0L
        println("HOME-CATALOGO-GRANDE: ${beats.size} batidas, maior buraco da main = ${maxGap}ms")
        val phaseText =
            phases.joinToString(", ") { (name, at) -> "$name@${at - phases.first().second}ms" }
        assertTrue(
            "main thread bloqueada por ${maxGap}ms com catálogo grande " +
                "(limite ${MAX_GAP_MS}ms; fases: $phaseText)",
            maxGap < MAX_GAP_MS,
        )
    }

    private companion object {
        const val HEARTBEAT_MS: Long = 50
        const val SETTLE_MS: Long = 400
        const val MAX_GAP_MS: Long = 1_000
    }
}
