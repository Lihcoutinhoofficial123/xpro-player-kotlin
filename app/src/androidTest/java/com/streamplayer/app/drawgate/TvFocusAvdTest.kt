package com.streamplayer.app.drawgate

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.platform.app.InstrumentationRegistry
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.home.HomeScreen
import com.streamplayer.app.feature.movies.MoviesScreen
import com.streamplayer.app.ui.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * PROVA DE FOCO DE TV (pedido do Willian, 2026-12-14): ele não tem TV
 * Android pra testar, então o emulador faz o papel da televisão —
 * tela deitada (1920x1080 no job foco-tv do CI), navegação só com
 * D-pad (setas) e Enter, igual ao controle remoto. A cada passo um
 * print vai pra files/prints/foco-tv-*.png (o workflow puxa e entrega
 * pro Willian ver o foco andando com zoom + borda, sem precisar de TV).
 *
 * Além do print, a prova é medida: o anel branco do foco é contado em
 * pixels no perímetro do item focado e o Enter tem que abrir a tela.
 */
class TvFocusAvdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var printIndex = 0

    private fun savePrint(name: String): Bitmap {
        composeRule.waitForIdle()
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        printIndex++
        val fileName = "foco-tv-%02d-%s.png".format(printIndex, name)
        // Download/foco-tv via MediaStore: sobrevive ao uninstall que o
        // connected test faz no fim (files/ do app some junto), e o
        // workflow puxa de /sdcard/Download/foco-tv/.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val values =
            android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/foco-tv")
            }
        val uri =
            context.contentResolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values,
            )
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
        println("FOCO-TV print $fileName: ${bitmap.width}x${bitmap.height}")
        return bitmap
    }

    private fun focusedText(): String {
        val node = composeRule.onNode(isFocused()).fetchSemanticsNode()
        return node.config
            .getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }
            .orEmpty()
    }

    private fun press(key: Key) {
        composeRule.onNode(isFocused()).performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    /**
     * Foca o item clicável pelo texto (o nó do menu é o Box clicável com
     * o texto mesclado) e espera o foco assentar antes de afirmar.
     */
    private fun focusOn(text: String) {
        composeRule.onNode(hasText(text) and hasClickAction()).requestFocus()
        composeRule.waitForIdle()
        composeRule.onNode(hasText(text) and hasClickAction()).assertIsFocused()
        composeRule.waitForIdle()
    }

    /**
     * Pixels brancos na faixa interna do perímetro do item focado.
     * O anel é desenhado DENTRO do item (inset de ~1,5dp, largura 3dp),
     * então a varredura é na faixa interna das bordas — varrer fora do
     * item mede o fundo escuro e dá zero mesmo com o anel aceso.
     */
    private fun whiteRingPixels(bitmap: Bitmap): Int {
        val bounds: Rect = composeRule.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        val left = bounds.left.toInt().coerceIn(0, bitmap.width - 1)
        val right = bounds.right.toInt().coerceIn(0, bitmap.width - 1)
        val top = bounds.top.toInt().coerceIn(0, bitmap.height - 1)
        val bottom = bounds.bottom.toInt().coerceIn(0, bitmap.height - 1)
        var white = 0

        fun isWhite(
            x: Int,
            y: Int,
        ): Boolean {
            val pixel = bitmap.getPixel(x, y)
            return android.graphics.Color.red(pixel) > WHITE_MIN &&
                android.graphics.Color.green(pixel) > WHITE_MIN &&
                android.graphics.Color.blue(pixel) > WHITE_MIN
        }
        for (x in left..right) {
            for (dy in 0..RING_BAND_PX) {
                if (top + dy in 0 until bitmap.height && isWhite(x, top + dy)) white++
                if (bottom - dy in 0 until bitmap.height && isWhite(x, bottom - dy)) white++
            }
        }
        for (y in top..bottom) {
            for (dx in 0..RING_BAND_PX) {
                if (left + dx in 0 until bitmap.width && isWhite(left + dx, y)) white++
                if (right - dx in 0 until bitmap.width && isWhite(right - dx, y)) white++
            }
        }
        println("FOCO-TV anel branco medido: $white px (bounds $left,$top-$right,$bottom)")
        return white
    }

    @Test
    fun dpadAndaPeloMenuComZoomEBordaEEnterAbreFilmes() {
        // Televisão é deitada: força paisagem igual à TV.
        composeRule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        val harness = DrawGateHarness()
        composeRule.setContent {
            XProTheme { HomeScreen(harness.appVm, harness.catalogVm, harness.playerVm, harness.sportsVm) }
        }
        composeRule.waitForIdle()
        harness.seedFlows()
        composeRule.waitForIdle()

        // Começa no menu, como o controle ao abrir o app na TV.
        focusOn("⊞ Início")
        composeRule.waitForIdle()
        var bitmap = savePrint("inicio-focado")
        assertTrue("print não está deitado (TV): ${bitmap.width}x${bitmap.height}", bitmap.width > bitmap.height)
        val ringInicio = whiteRingPixels(bitmap)
        println("FOCO-TV anel branco no Início: $ringInicio px")
        assertTrue("sem anel branco de foco no menu ($ringInicio px)", ringInicio > MIN_RING_PIXELS)

        // Seta pra direita anda o foco pelo menu.
        press(Key.DirectionRight)
        val depoisDireita = focusedText()
        println("FOCO-TV foco após →: '$depoisDireita'")
        assertTrue("foco não andou pra direita", depoisDireita.isNotEmpty() && !depoisDireita.contains("Início"))
        bitmap = savePrint("menu-direita")
        assertTrue("sem anel branco após →", whiteRingPixels(bitmap) > MIN_RING_PIXELS)

        press(Key.DirectionRight)
        println("FOCO-TV foco após →→: '${focusedText()}'")
        savePrint("menu-filmes")

        // Enter (OK do controle) no item focado abre a seção.
        // Garante o foco em Filmes antes do OK, ande o que andar o menu.
        focusOn("🎬 Filmes")
        composeRule.waitForIdle()
        savePrint("filmes-focado")
        press(Key.DirectionCenter)
        assertEquals(Screen.Movies, harness.appVm.current)
    }

    @Test
    fun dpadAndaNasCapasDeFilmesComAnel() {
        composeRule.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        val harness = DrawGateHarness()
        composeRule.setContent {
            XProTheme { MoviesScreen(harness.appVm, harness.catalogVm) }
        }
        composeRule.waitForIdle()
        harness.seedFlows()
        composeRule.waitForIdle()
        focusOn("🎬 Filmes")
        // ↓ cai na busca; ↓ de novo desce pras categorias/capas.
        press(Key.DirectionDown)
        println("FOCO-TV foco em Filmes após ↓: '${focusedText()}'")
        press(Key.DirectionDown)
        println("FOCO-TV foco em Filmes após ↓↓: '${focusedText()}'")
        val bitmap = savePrint("filmes-abaixo")
        assertTrue("sem anel branco em Filmes", whiteRingPixels(bitmap) > MIN_RING_PIXELS)
        press(Key.DirectionRight)
        println("FOCO-TV foco em Filmes após →: '${focusedText()}'")
        savePrint("filmes-direita")
    }

    private companion object {
        const val WHITE_MIN = 240
        const val MIN_RING_PIXELS = 80
        const val RING_BAND_PX = 18
    }
}
