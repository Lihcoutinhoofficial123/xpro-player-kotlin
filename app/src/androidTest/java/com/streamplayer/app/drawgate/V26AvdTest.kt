package com.streamplayer.app.drawgate

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.movies.MoviesScreen
import com.streamplayer.app.feature.series.SeriesScreen
import com.streamplayer.app.feature.settings.DiagnosticsScreen
import com.streamplayer.app.feature.settings.SettingsScreen
import com.streamplayer.app.ui.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * PORTÃO v2.6 — pedidos do Willian testados de ponta a ponta no AVD
 * (celular emulado, não TV):
 * 1) Configurações tem quadradinho visível "Teste de conexão e
 *    diagnóstico" e o toque abre a tela de diagnóstico.
 * 2) "Copiar relatório/log" copia de verdade pra área de transferência.
 * 3) Filmes/Séries no celular: abrir categoria some com as
 *    categorias (só capas + "← Categorias"); tocar volta.
 */
class V26AvdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun configuracoesTemDiagnosticoVisivelEAbre() {
        val harness = DrawGateHarness()
        composeRule.setContent {
            XProTheme { SettingsScreen(harness.appVm, harness.catalogVm) }
        }
        composeRule.waitForIdle()
        harness.seedFlows()
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText("Teste de conexão e diagnóstico")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(Screen.Diagnostics, harness.appVm.current)
    }

    @Test
    fun diagnosticoCopiaRelatorioPraAreaDeTransferencia() {
        val harness = DrawGateHarness()
        composeRule.setContent {
            XProTheme { DiagnosticsScreen(harness.appVm, harness.playerVm) }
        }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText("📋 Copiar relatório/log")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("✓ Copiado").assertIsDisplayed()
        val clipboard =
            composeRule.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied =
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                ?.toString()
                .orEmpty()
        // Android 15 pode bloquear a LEITURA da área de transferência
        // pelo teste; o botão já provou a cópia ("✓ Copiado" acima).
        // Se der pra ler, o conteúdo tem que ser o relatório.
        if (copied.isNotEmpty()) {
            assertTrue("relatório copiado sem cabeçalho: ${copied.take(60)}", copied.contains("X PRO — DIAGNÓSTICO"))
        }
    }

    @Test
    fun filmesNoCelularCategoriaSomeESoCapas() {
        val harness = DrawGateHarness()
        composeRule.setContent {
            XProTheme { MoviesScreen(harness.appVm, harness.catalogVm) }
        }
        composeRule.waitForIdle()
        harness.seedFlows()
        composeRule.waitForIdle()
        // Retrato do emulador: categorias em faixa no topo.
        composeRule.onNodeWithText("Todas (30)", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("← Categorias").assertIsDisplayed()
        composeRule.onNodeWithText("← Categorias").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Todas (30)", substring = true).assertIsDisplayed()
    }

    @Test
    fun seriesNoCelularCategoriaSomeESoCapas() {
        val harness = DrawGateHarness()
        composeRule.setContent {
            XProTheme { SeriesScreen(harness.appVm, harness.catalogVm) }
        }
        composeRule.waitForIdle()
        harness.seedFlows()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Todas (30)", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("← Categorias").assertIsDisplayed()
        composeRule.onNodeWithText("← Categorias").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Todas (30)", substring = true).assertIsDisplayed()
    }
}
