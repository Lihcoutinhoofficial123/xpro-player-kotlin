package com.streamplayer.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.streamplayer.app.designsystem.LocalAppLanguage
import com.streamplayer.app.designsystem.XProTheme
import com.streamplayer.app.feature.cast.CastActorScreen
import com.streamplayer.app.feature.diagnostics.CrashCapture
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
import com.streamplayer.app.feature.player.PlayerHolder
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
import com.streamplayer.app.feature.sports.SportsViewModel
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.Screen

private const val SCROLL_TRACE_INTERVAL_MS: Long = 700
private const val SCROLL_TRACE_MIN_PX: Float = 40f

class MainActivity : ComponentActivity() {
    private val appVm: AppViewModel by viewModels()
    private val catalogVm: CatalogViewModel by viewModels()
    private val playerVm: PlayerViewModel by viewModels()
    private val sportsVm: SportsViewModel by viewModels()

    /**
     * Picture-in-Picture: sair do app com um canal AO VIVO tocando no player
     * pequeno entra em PiP onde o aparelho suporta (API 26+; minSdk é 24).
     * VOD não usa este caminho: filme/série tocam na PlayerActivity, que tem
     * o PiP dela.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val np = playerVm.nowPlaying.value
            if (np != null && np.kind == "live") {
                runCatching {
                    enterPictureInPictureMode(
                        android.app.PictureInPictureParams
                            .Builder()
                            .setAspectRatio(android.util.Rational(16, 9))
                            .build(),
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        CrashCapture.setForeground(true, "MainActivity")
        // Voltou da tela cheia: carência pro vigia + migalha de volta pro
        // topo da pilha (antes ficava "Player em tela cheia" pra sempre).
        PlayerHolder.noteActivityTransition()
        appVm.restoreBreadcrumb()
    }

    override fun onPause() {
        // Em PiP o vídeo segue visível: não é segundo plano.
        val inPip =
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && isInPictureInPictureMode
        if (!inPip) CrashCapture.setForeground(false, "MainActivity")
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashCapture.trace("Abertura", "MainActivity criada")
        // Primeiro frame desenhado: prova de quanto a abertura levou.
        window.decorView.post {
            CrashCapture.trace("Abertura", "primeira tela desenhada")
        }
        // LOG SEM TELA DE ERRO (v2.10, ideia do Willian): relatório
        // pendente NÃO bloqueia a abertura — o app abre normal e um
        // balãozinho discreto oferece enviar o log direto pro fornecedor.
        val pendingReport = CrashCapture.pendingReport(this)
        appVm.loadBackdrops()
        // Continuar assistindo: a PlayerActivity reporta o progresso pelo holder;
        // aqui ele vira saveResume de verdade (na v1 o saveResume nunca era chamado).
        playerVm.onProgress = { np, pos, dur ->
            val session = appVm.uiState.value.session
            if (session != null && (np.kind == "movie" || np.kind == "episode")) {
                val origin =
                    if (np.accountKey.isNotBlank() && np.originalId.isNotBlank()) {
                        np.accountKey to np.originalId
                    } else {
                        catalogVm.originOfDisplayed(np.kind, np.itemId)
                    }
                if (origin != null) {
                    catalogVm.saveResumeForAccount(
                        accountKey = origin.first,
                        kind = np.kind,
                        originalId = origin.second,
                        seriesOriginalId =
                            np.seriesId?.let { sid ->
                                catalogVm.originOfDisplayed("series", sid)?.second ?: sid
                            },
                        name = np.title,
                        image = np.image,
                        positionMs = pos,
                        durationMs = dur,
                    )
                } else {
                    catalogVm.saveResume(
                        s = session,
                        kind = np.kind,
                        itemId = np.itemId,
                        seriesId = np.seriesId,
                        name = np.title,
                        image = np.image,
                        positionMs = pos,
                        durationMs = dur,
                    )
                }
            }
        }
        setContent {
            var report by remember { mutableStateOf(pendingReport) }

            val uiState by appVm.uiState.collectAsState()
            // Segunda lista guardada volta ao entrar na principal (sem
            // auto-login: só depois do toque de entrar do cliente).
            LaunchedEffect(uiState.session?.accountKey) {
                if (uiState.session != null) {
                    runCatching { catalogVm.restoreSecondList() }
                } else {
                    // Saiu da lista: catálogo dela some (próxima conta não
                    // vê item da anterior, nem se a carga nova falhar).
                    catalogVm.resetSessionState()
                }
            }
            val stack by appVm.stack.collectAsState()

            // Modo Horizontal ↔ persistido (Configurações/toolbar): ligado
            // força paisagem de verdade; desligado devolve a rotação livre
            // do aparelho (orientação "default" da regra do Willian).
            val horizontalMode by remember {
                (application as XProApp).settings.horizontalMode
            }.collectAsState(initial = false)
            LaunchedEffect(horizontalMode) {
                requestedOrientation =
                    if (horizontalMode) {
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    } else {
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
            }

            // Canal favorito/buscado tocando com a superfície VISÍVEL: tocar
            // num canal ao vivo nos Favoritos ou na Busca leva pra tela Ao
            // Vivo, onde o player pequeno aparece — nunca toca "no escuro".
            val nowPlaying by playerVm.nowPlaying.collectAsState()
            LaunchedEffect(nowPlaying?.itemId, nowPlaying?.kind) {
                val np = nowPlaying
                val here = appVm.current
                if (np != null && np.kind == "live" && (here is Screen.Search || here is Screen.Favorites)) {
                    appVm.navigateTo(Screen.Live)
                }
            }

            // Migalha de contexto pro relatório de erro.
            LaunchedEffect(stack.last()) {
                CrashCapture.breadcrumb(stack.last().label)
                // Sair do Ao Vivo PARA o som (v2.8): canal tocando no player
                // pequeno não continua por trás de Filmes/Séries/Início.
                // Tela cheia aberta é exceção (o canal está visível lá).
                val np = playerVm.nowPlaying.value
                val orphanLive =
                    stack.last() !is Screen.Live &&
                        np?.kind == "live" &&
                        !com.streamplayer.app.feature.player.PlayerHolder.fullscreenOpen
                if (orphanLive && np != null) {
                    CrashCapture.trace("Player", "saiu do Ao Vivo — som parado: ${np.title}")
                    playerVm.stopAndClear()
                }
            }

            // Cada rolada entra na trilha (ordem do Willian): conexão de
            // nested scroll na raiz captura listas/grades de todas as telas,
            // acumulando o deslocamento e registrando ao parar/direção.
            val scrollTrace: NestedScrollConnection =
                remember {
                    object : NestedScrollConnection {
                        private var accX = 0f
                        private var accY = 0f
                        private var lastLogMs = 0L

                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            accX += consumed.x
                            accY += consumed.y
                            val now = android.os.SystemClock.elapsedRealtime()
                            val scrolledEnough =
                                kotlin.math.abs(accX) > SCROLL_TRACE_MIN_PX ||
                                    kotlin.math.abs(accY) > SCROLL_TRACE_MIN_PX
                            if (now - lastLogMs > SCROLL_TRACE_INTERVAL_MS && scrolledEnough) {
                                val dir =
                                    when {
                                        kotlin.math.abs(accY) >= kotlin.math.abs(accX) ->
                                            if (accY < 0) "pra baixo" else "pra cima"
                                        accX < 0 -> "pra direita"
                                        else -> "pra esquerda"
                                    }
                                CrashCapture.trace(
                                    "Rolada",
                                    "$dir (" +
                                        "${kotlin.math.abs(accY).toInt()}px vertical, " +
                                        "${kotlin.math.abs(accX).toInt()}px horizontal)",
                                )
                                accX = 0f
                                accY = 0f
                                lastLogMs = now
                            }
                            return Offset.Zero
                        }
                    }
                }

            XProTheme(theme = uiState.theme, accentArgb = uiState.accentArgb) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalAppLanguage provides uiState.language,
                ) {
                    // Insets da barra de status/navegação: com targetSdk 36 o conteúdo
                    // é edge-to-edge e na v1 ficava EMBAIXO da barra de status
                    // (títulos e chips cortados nas fotos do teste).
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .windowInsetsPadding(WindowInsets.systemBars)
                            .nestedScroll(scrollTrace),
                    ) {
                        when (val screen = stack.last()) {
                            is Screen.Profiles -> ProfilesScreen(appVm)
                            is Screen.Login -> LoginScreen(appVm, catalogVm)
                            is Screen.QrActivation -> QrActivationScreen(appVm)
                            is Screen.Seller -> SellerScreen(appVm)
                            is Screen.Home -> HomeScreen(appVm, catalogVm, playerVm, sportsVm)
                            is Screen.Live -> LiveScreen(appVm, catalogVm, playerVm)
                            is Screen.Movies -> MoviesScreen(appVm, catalogVm)
                            is Screen.MovieDetail -> MovieDetailScreen(appVm, catalogVm, playerVm, screen)
                            is Screen.Series -> SeriesScreen(appVm, catalogVm)
                            is Screen.SeriesDetail -> SeriesDetailScreen(appVm, catalogVm, playerVm, screen)
                            is Screen.CastActor -> CastActorScreen(appVm, catalogVm, screen)
                            is Screen.Search -> SearchScreen(appVm, catalogVm, playerVm)
                            is Screen.Favorites -> FavoritesScreen(appVm, catalogVm, playerVm)
                            is Screen.Downloads -> DownloadsScreen(appVm, catalogVm, playerVm)
                            is Screen.Sports -> SportsScreen(appVm, catalogVm, playerVm, sportsVm)
                            is Screen.Guide -> GuideScreen(appVm, catalogVm, playerVm)
                            is Screen.Radio -> RadioScreen(appVm, catalogVm, playerVm)
                            is Screen.Recordings -> RecordingsScreen(appVm)
                            is Screen.Settings -> SettingsScreen(appVm, catalogVm)
                            is Screen.Renew -> RenewScreen(appVm)
                            is Screen.Diagnostics -> DiagnosticsScreen(appVm, playerVm)
                            is Screen.Stalker -> StalkerScreen(appVm, catalogVm)
                        }
                        // Balão de log por cima, sem bloquear o app (v2.10).
                        report?.let { pending ->
                            LogBalloon(
                                report = pending,
                                onClearAndContinue = {
                                    CrashCapture.clearReport(this@MainActivity)
                                    report = null
                                },
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(16.dp),
                            )
                        }
                    }

                    // Voltar por estado: um passo na pilha por toque.
                    // Na raiz, NÃO fecha o app nem abre modal (regra do Willian).
                    // (A tela cheia do player é a PlayerActivity: o Voltar lá fecha
                    // só o player, pelo BackHandler dela.)
                    BackHandler(enabled = true) {
                        appVm.backOneStep()
                    }
                }
            }
        }
    }
}
