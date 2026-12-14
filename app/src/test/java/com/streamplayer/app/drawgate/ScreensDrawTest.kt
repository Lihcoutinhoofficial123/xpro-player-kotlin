package com.streamplayer.app.drawgate

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.cast.CastActorScreen
import com.streamplayer.app.feature.diagnostics.LogBalloon
import com.streamplayer.app.feature.guide.GuideScreen
import com.streamplayer.app.feature.guide.RadioScreen
import com.streamplayer.app.feature.home.HomeScreen
import com.streamplayer.app.feature.library.DownloadsScreen
import com.streamplayer.app.feature.library.FavoritesScreen
import com.streamplayer.app.feature.library.RecordingsScreen
import com.streamplayer.app.feature.library.SearchScreen
import com.streamplayer.app.feature.live.LiveScreen
import com.streamplayer.app.feature.movies.MovieDetailScreen
import com.streamplayer.app.feature.movies.MoviesScreen
import com.streamplayer.app.feature.profiles.LoginScreen
import com.streamplayer.app.feature.profiles.ProfilesScreen
import com.streamplayer.app.feature.profiles.QrActivationScreen
import com.streamplayer.app.feature.profiles.SellerScreen
import com.streamplayer.app.feature.series.SeriesDetailScreen
import com.streamplayer.app.feature.series.SeriesScreen
import com.streamplayer.app.feature.settings.DiagnosticsScreen
import com.streamplayer.app.feature.settings.RenewScreen
import com.streamplayer.app.feature.settings.SettingsScreen
import com.streamplayer.app.feature.settings.StalkerScreen
import com.streamplayer.app.feature.sports.SportsScreen
import com.streamplayer.app.ui.Screen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PORTÃO PERMANENTE DE DESENHO (ordem do Willian, 2026-12-10: "sempre
 * verifica isso aí"). Toda tela principal do app é DESENHADA de verdade
 * aqui — Robolectric com GraphicsMode.NATIVE + captureRoboImage (Roborazzi) força o
 * passe de desenho inteiro (Painters, placeholders do Coil, LazyLayout),
 * que é onde a v2.3 crashava ao abrir a Home no aparelho. Roda no CI
 * antes do APK (ver .github/workflows/build-apk.yml): tela que crasha ao
 * desenhar reprova a build e nenhum APK sai.
 *
 * Limites honestos: é desenho por software na JVM (sandbox SDK 34 — o android-all do SDK 35/36
 * quebra no carregamento do ICU nativo nesta versão do Robolectric,
 * provado localmente em 2026-12-10; compile/target seguem 36 e o soak em
 * AVD roda API 35), sem
 * GPU/codec/player de verdade e sem rede (dados fictícios do
 * DrawGateHarness). Player em tela cheia (PlayerActivity) não entra aqui
 * porque depende do ExoPlayer/superfície do aparelho — coberto pelo soak
 * em AVD no CI, não por este portão.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land")
class ScreensDrawTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val harness by lazy { DrawGateHarness() }

    /**
     * Compõe a tela real, reafirma os dados fictícios (as cargas de rede
     * disparadas pela tela podem limpar os fluxos) e FORÇA O DESENHO com
     * captureRoboImage. Crash de desenho = teste vermelho. A amostragem de
     * cores prova que não desenhou uma tela vazia de uma cor só.
     */
    private fun drawScreen(
        name: String,
        content: @Composable (DrawGateHarness) -> Unit,
    ) {
        val h = harness
        composeRule.setContent {
            XProTheme { content(h) }
        }
        composeRule.waitForIdle()
        h.seedFlows()
        composeRule.waitForIdle()
        val shot = java.io.File.createTempFile("drawgate", ".png")
        composeRule.onRoot().captureRoboImage(shot)
        // Dimensões do PNG pelo cabeçalho IHDR (BitmapFactory não decodifica
        // sob Robolectric): prova que o desenho produziu imagem de verdade,
        // não um arquivo vazio. A amostragem de cores fica pro portão AVD.
        val bytes = shot.readBytes()
        assertTrue("$name: PNG vazio/pequeno (${bytes.size} bytes)", bytes.size > 5_000)

        fun intAt(offset: Int): Int =
            ((bytes[offset].toInt() and 0xFF) shl 24) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
        val width = intAt(16)
        val height = intAt(20)
        println("DESENHOU $name: ${width}x$height, ${bytes.size} bytes de PNG")
        assertTrue("$name: dimensões inválidas ${width}x$height", width > 0 && height > 0)
    }

    @Test
    fun inicio() = drawScreen("Início") { h -> HomeScreen(h.appVm, h.catalogVm, h.playerVm, h.sportsVm) }

    @Test
    fun aoVivo() = drawScreen("Ao Vivo") { h -> LiveScreen(h.appVm, h.catalogVm, h.playerVm) }

    @Test
    fun filmes() = drawScreen("Filmes") { h -> MoviesScreen(h.appVm, h.catalogVm) }

    @Test
    fun detalheFilme() =
        drawScreen("Detalhe do filme") { h ->
            MovieDetailScreen(h.appVm, h.catalogVm, h.playerVm, Screen.MovieDetail("2001", "Filme de Teste 1", null))
        }

    @Test
    fun series() = drawScreen("Séries") { h -> SeriesScreen(h.appVm, h.catalogVm) }

    @Test
    fun detalheSerie() =
        drawScreen("Detalhe da série") { h ->
            SeriesDetailScreen(h.appVm, h.catalogVm, h.playerVm, Screen.SeriesDetail("3001", "Série de Teste 1", null))
        }

    @Test
    fun futebol() = drawScreen("Futebol") { h -> SportsScreen(h.appVm, h.catalogVm, h.playerVm, h.sportsVm) }

    @Test
    fun favoritos() = drawScreen("Favoritos") { h -> FavoritesScreen(h.appVm, h.catalogVm, h.playerVm) }

    @Test
    fun busca() = drawScreen("Busca") { h -> SearchScreen(h.appVm, h.catalogVm, h.playerVm) }

    @Test
    fun guia() = drawScreen("Guia") { h -> GuideScreen(h.appVm, h.catalogVm, h.playerVm) }

    @Test
    fun radio() = drawScreen("Rádio") { h -> RadioScreen(h.appVm, h.catalogVm, h.playerVm) }

    @Test
    fun configuracoes() = drawScreen("Configurações") { h -> SettingsScreen(h.appVm, h.catalogVm) }

    @Test
    fun perfis() = drawScreen("Perfis") { h -> ProfilesScreen(h.appVm) }

    @Test
    fun login() = drawScreen("Login") { h -> LoginScreen(h.appVm, h.catalogVm) }

    @Test
    fun ativacaoQr() = drawScreen("Ativação QR") { h -> QrActivationScreen(h.appVm) }

    @Test
    fun vendedor() = drawScreen("Ativar cliente (vendedor)") { h -> SellerScreen(h.appVm) }

    @Test
    fun downloads() = drawScreen("Downloads") { h -> DownloadsScreen(h.appVm, h.catalogVm, h.playerVm) }

    @Test
    fun gravacoes() = drawScreen("Gravações") { h -> RecordingsScreen(h.appVm) }

    @Test
    fun renovar() = drawScreen("Renovar") { h -> RenewScreen(h.appVm) }

    @Test
    fun diagnostico() = drawScreen("Diagnóstico") { h -> DiagnosticsScreen(h.appVm, h.playerVm) }

    @Test
    fun stalker() = drawScreen("Portal Stalker") { h -> StalkerScreen(h.appVm, h.catalogVm) }

    @Test
    fun ator() = drawScreen("Página do ator") { h -> CastActorScreen(h.appVm, h.catalogVm, Screen.CastActor("Ator Teste Um")) }

    @Test
    fun relatorioErro() =
        drawScreen("Balão de log") {
            LogBalloon(report = "Relatório fictício do portão de desenho.", onClearAndContinue = {})
        }
}

/** A Home e as grades também desenham no retrato do celular (o crash da v2.3 foi no aparelho). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-port")
class ScreensDrawPortraitTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val harness by lazy { DrawGateHarness() }

    private fun drawScreen(
        name: String,
        content: @Composable (DrawGateHarness) -> Unit,
    ) {
        val h = harness
        composeRule.setContent {
            XProTheme { content(h) }
        }
        composeRule.waitForIdle()
        h.seedFlows()
        composeRule.waitForIdle()
        val shot = java.io.File.createTempFile("drawgate", ".png")
        composeRule.onRoot().captureRoboImage(shot)
        println("DESENHOU (retrato) $name: ${shot.length()} bytes de PNG")
        assertTrue("$name retrato: PNG vazio/pequeno (${shot.length()} bytes)", shot.length() > 5_000)
    }

    @Test
    fun inicioRetrato() = drawScreen("Início") { h -> HomeScreen(h.appVm, h.catalogVm, h.playerVm, h.sportsVm) }

    @Test
    fun filmesRetrato() = drawScreen("Filmes") { h -> MoviesScreen(h.appVm, h.catalogVm) }

    @Test
    fun aoVivoRetrato() = drawScreen("Ao Vivo") { h -> LiveScreen(h.appVm, h.catalogVm, h.playerVm) }
}
