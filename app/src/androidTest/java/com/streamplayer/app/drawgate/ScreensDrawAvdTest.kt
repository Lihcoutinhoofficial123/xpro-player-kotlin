package com.streamplayer.app.drawgate

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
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

/**
 * PORTÃO PRINCIPAL DE DESENHO (regra do Willian, 2026-12-10: usar desde o
 * começo a melhor ferramenta gratuita — "se tem no jogo, é pra usar").
 * Este teste roda no AVD acelerado do GitHub Actions com o APK instalado:
 * TODAS as telas principais desenhadas de verdade no Android emulado
 * (desenho real, processo real), com os mesmos dados fictícios
 * determinísticos do DrawGateHarness. O portão JVM/Robolectric
 * (ScreensDrawTest) é a camada complementar rápida; este é o principal e
 * o job do APK depende dele no workflow.
 */
class ScreensDrawAvdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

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
        val image = composeRule.onRoot().captureToImage()
        assertTrue("$name: imagem vazia", image.width > 0 && image.height > 0)
        val bitmap = image.asAndroidBitmap()
        val colors = mutableSetOf<Int>()
        var x = 0
        while (x < bitmap.width) {
            var y = 0
            while (y < bitmap.height) {
                colors += bitmap.getPixel(x, y)
                y += 17
            }
            x += 17
        }
        println("DESENHOU-AVD $name: ${image.width}x${image.height}, ${colors.size} cores amostradas")
        assertTrue("$name: desenhou tela de uma cor só (${colors.size} cores)", colors.size >= 8)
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
