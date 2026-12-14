package com.streamplayer.app.feature.library

import android.Manifest
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.AppHeader
import com.streamplayer.app.designsystem.PosterCard
import com.streamplayer.app.designsystem.PosterGrid
import com.streamplayer.app.designsystem.SearchFieldV41
import com.streamplayer.app.designsystem.SectionNav
import com.streamplayer.app.designsystem.V41Button
import com.streamplayer.app.designsystem.XProBorder
import com.streamplayer.app.designsystem.XProTextDim
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.designsystem.tvFocusHighlight
import com.streamplayer.app.integrations.DownloadWorker
import com.streamplayer.app.integrations.RecordingManager
import com.streamplayer.app.integrations.TeamInfo
import com.streamplayer.app.integrations.TheSportsDbProvider
import com.streamplayer.app.integrations.db.DownloadEntity
import com.streamplayer.app.integrations.db.RecordingEntity
import com.streamplayer.app.integrations.db.effectiveStartMs
import com.streamplayer.app.integrations.db.effectiveStopMs
import com.streamplayer.app.ui.AdultPinDialog
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.NowPlaying
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.app.ui.guard
import com.streamplayer.app.ui.rememberAdultGate
import com.streamplayer.core.SportsMatcher
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Busca inteligente (Refino 2): procura por nome, ator, diretor, gênero,
 * categoria do canal E times (via provedor esportivo), sem acento importar.
 */
@Composable
fun SearchScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
) {
    val context = LocalContext.current
    val session =
        appVm.uiState
            .collectAsState()
            .value.session ?: return
    val live by catalogVm.live.collectAsState()
    val movies by catalogVm.movies.collectAsState()
    val series by catalogVm.series.collectAsState()
    val favorites by remember(session) { catalogVm.favoritesFlow(session) }.collectAsState(initial = emptyList())
    val favoriteTeams = favorites.filter { it.kind == "team" }.map { it.itemId }.toSet()
    val query by catalogVm.searchQuery.collectAsState()
    var teams by remember { mutableStateOf<List<TeamInfo>>(emptyList()) }
    val adultGate = rememberAdultGate()
    val xpro = remember { context.applicationContext as XProApp }
    val scope = rememberCoroutineScope()

    LaunchedEffect(session) {
        catalogVm.loadLive(session)
        catalogVm.loadMovies(session)
        catalogVm.loadSeries(session)
    }
    // Times: consulta o provedor com debounce (não a cada tecla).
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 3) {
            teams = emptyList()
            return@LaunchedEffect
        }
        delay(400)
        teams =
            runCatching {
                val app = context.applicationContext as XProApp
                val key = app.settings.sportsApiKey.first()
                TheSportsDbProvider(key).searchTeams(q)
            }.getOrDefault(emptyList())
    }

    val q = SportsMatcher.normalize(query.trim())
    val active = q.length >= 2
    val liveCatNames = live.categories.associate { it.categoryId to it.categoryName }
    val movieCatNames = movies.categories.associate { it.categoryId to it.categoryName }
    val seriesCatNames = series.categories.associate { it.categoryId to it.categoryName }
    val catalogLoading = live.loading || movies.loading || series.loading
    val catalogError = live.error ?: movies.error ?: series.error
    val liveResults =
        if (active) {
            live.items
                .filter {
                    SportsMatcher.normalize(it.name).contains(q) ||
                        SportsMatcher.normalize(liveCatNames[it.categoryId] ?: "").contains(q)
                }.take(30)
        } else {
            emptyList()
        }
    val movieResults =
        if (active) {
            movies.items
                .filter {
                    SportsMatcher.normalize(it.name).contains(q)
                }.take(30)
        } else {
            emptyList()
        }
    val seriesResults =
        if (active) {
            series.items
                .filter {
                    SportsMatcher.normalize(it.name).contains(q) ||
                        SportsMatcher.normalize(it.cast ?: "").contains(q) ||
                        SportsMatcher.normalize(it.director ?: "").contains(q) ||
                        SportsMatcher.normalize(it.genre ?: "").contains(q)
                }.take(30)
        } else {
            emptyList()
        }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = {
                playerVm.stopAndClear()
                appVm.logout()
            },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "") { screen -> appVm.navigateToTab(screen) }
        AdultPinDialog(adultGate)
        SearchFieldV41(value = query, onChange = { catalogVm.searchQuery.value = it }, modifier = Modifier.fillMaxWidth())
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (teams.isNotEmpty()) {
                item { Text("Times", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                items(teams) { team ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .tvFocusClickable(shape = RoundedCornerShape(10.dp), focusedScale = 1.03f) { appVm.navigateTo(Screen.Sports) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("⚽ ${team.name}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            if (team.league.isNotBlank()) Text(team.league, color = Color.LightGray, fontSize = 12.sp)
                        }
                        IconButton(modifier = Modifier.tvFocusHighlight(shape = CircleShape), onClick = {
                            catalogVm.toggleFavorite(session, "team", team.name, team.name, team.badgeUrl, team.league)
                        }) {
                            val fav = team.name in favoriteTeams
                            Icon(
                                if (fav) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = "Favoritar ${team.name}",
                                tint = if (fav) Color(0xFFFFC93C) else Color(0xFF9AA0AC),
                            )
                        }
                    }
                }
            }
            if (liveResults.isNotEmpty()) {
                item { Text("Canais", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                items(liveResults) { ch ->
                    ResultRow("📺 ${ch.name}", liveCatNames[ch.categoryId] ?: "Ao vivo") {
                        scope.launch {
                            adultGate.guard(xpro, liveCatNames[ch.categoryId] ?: ch.name) {
                                scope.launch {
                                    val url = catalogVm.resolveLivePlayUrl(session, ch)
                                    if (url.isNullOrBlank()) {
                                        libraryToast(context, "Não consegui abrir este canal nesta lista.")
                                    } else {
                                        playerVm.play(
                                            NowPlaying(
                                                url,
                                                ch.name,
                                                "live",
                                                ch.streamId.toString(),
                                                image = ch.streamIcon,
                                                accountKey = ch.accountKey,
                                                originalId = ch.sourceId.toString(),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (movieResults.isNotEmpty()) {
                item { Text("Filmes", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                items(movieResults) { mv ->
                    ResultRow("🎬 ${mv.name}", "Filme") {
                        scope.launch {
                            adultGate.guard(xpro, movieCatNames[mv.categoryId] ?: mv.name) {
                                appVm.navigateTo(Screen.MovieDetail(mv.streamId.toString(), mv.name, mv.streamIcon))
                            }
                        }
                    }
                }
            }
            if (seriesResults.isNotEmpty()) {
                item { Text("Séries", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                items(seriesResults) { show ->
                    val hint =
                        when {
                            show.cast?.let { SportsMatcher.normalize(it).contains(q) } == true -> "Elenco: ${show.cast}"
                            show.genre?.let { SportsMatcher.normalize(it).contains(q) } == true -> show.genre
                            else -> "Série"
                        }
                    ResultRow("🍿 ${show.name}", hint) {
                        scope.launch {
                            adultGate.guard(xpro, seriesCatNames[show.categoryId] ?: show.name) {
                                appVm.navigateTo(Screen.SeriesDetail(show.seriesId.toString(), show.name, show.cover))
                            }
                        }
                    }
                }
            }
            if (active && teams.isEmpty() && liveResults.isEmpty() && movieResults.isEmpty() && seriesResults.isEmpty()) {
                item {
                    Text(
                        when {
                            catalogLoading -> "Carregando suas listas pra buscar…"
                            catalogError != null -> catalogError
                            else -> "Nada encontrado pra \"$query\"."
                        },
                        color = Color.LightGray,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, XProBorder, RoundedCornerShape(7.dp))
            .tvFocusClickable(shape = RoundedCornerShape(7.dp), focusedScale = 1.03f, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color.LightGray, fontSize = 12.sp)
        }
    }
}

/** Favoritos universais: canais, filmes, séries E times. */
@Composable
fun FavoritesScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
) {
    val session =
        appVm.uiState
            .collectAsState()
            .value.session ?: return
    val favorites by remember(session) { catalogVm.favoritesFlow(session) }.collectAsState(initial = emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val adultGate = rememberAdultGate()
    val xpro = remember { context.applicationContext as XProApp }
    val teams = favorites.filter { it.kind == "team" }
    val media = favorites.filter { it.kind != "team" }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = {
                playerVm.stopAndClear()
                appVm.logout()
            },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "favorites") { screen -> if (screen != Screen.Favorites) appVm.navigateToTab(screen) }
        AdultPinDialog(adultGate)
        if (favorites.isEmpty()) {
            Text(
                "Nenhum favorito ainda. Toque na estrela de um canal, filme, série ou time.",
                color = Color.LightGray,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            if (teams.isNotEmpty()) {
                Column(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Times", color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
                    teams.forEach { fav ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(7.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(1.dp, XProBorder, RoundedCornerShape(7.dp))
                                .tvFocusClickable(shape = RoundedCornerShape(7.dp), focusedScale = 1.03f) { appVm.navigateTo(Screen.Sports) }
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("⚽ ${fav.name}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(fav.category ?: "Time", color = Color.LightGray, fontSize = 12.sp)
                            }
                            Text("Ver jogos →", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                            IconButton(modifier = Modifier.tvFocusHighlight(shape = CircleShape), onClick = {
                                catalogVm.toggleFavorite(session, "team", fav.itemId, fav.name, fav.image, fav.category)
                            }) {
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = "Remover ${fav.name} dos favoritos",
                                    tint = Color(0xFFFFC93C),
                                )
                            }
                        }
                    }
                }
            }
            if (media.isNotEmpty()) {
                Text(
                    "Canais, filmes e séries",
                    color = Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                PosterGrid(
                    items = media,
                    columns = 3,
                    key = { "${it.accountKey}:${it.kind}:${it.itemId}" },
                    coverUrl = { it.image },
                    modifier = Modifier.fillMaxSize(),
                    spacingDp = 8,
                    verticalSpacingDp = 14,
                    adaptiveMinCardDp = 104,
                ) { fav, coverWidthPx ->
                    val displayedId =
                        catalogVm.displayedIdFor(fav.accountKey, fav.kind, fav.itemId)
                    Box {
                        PosterCard(
                            title = fav.name,
                            image = fav.image,
                            framed = true,
                            coverWidthPx = coverWidthPx,
                            badge =
                                when (fav.kind) {
                                    "live" -> "AO VIVO"
                                    "movie" -> "FILME"
                                    else -> "SÉRIE"
                                },
                        ) {
                            scope.launch {
                                adultGate.guard(xpro, fav.category ?: fav.name) {
                                    when (fav.kind) {
                                        "live" ->
                                            scope.launch {
                                                val url =
                                                    catalogVm.resolveFavoritePlayUrl(
                                                        session,
                                                        fav.accountKey,
                                                        fav.kind,
                                                        fav.itemId,
                                                    )
                                                if (url.isNullOrBlank()) {
                                                    libraryToast(context, "Não consegui abrir este canal nesta lista.")
                                                } else {
                                                    playerVm.play(
                                                        NowPlaying(
                                                            url,
                                                            fav.name,
                                                            "live",
                                                            displayedId,
                                                            image = fav.image,
                                                            accountKey = fav.accountKey,
                                                            originalId = fav.itemId,
                                                        ),
                                                    )
                                                }
                                            }
                                        "movie" ->
                                            appVm.navigateTo(
                                                Screen.MovieDetail(displayedId, fav.name, fav.image),
                                            )
                                        else ->
                                            appVm.navigateTo(
                                                Screen.SeriesDetail(displayedId, fav.name, fav.image),
                                            )
                                    }
                                }
                            }
                        }
                        // Remover daqui mesmo: a lista atualiza na hora.
                        Text(
                            "⭐",
                            fontSize = 16.sp,
                            modifier =
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .tvFocusClickable(shape = RoundedCornerShape(6.dp)) {
                                        catalogVm.toggleFavorite(
                                            session,
                                            fav.kind,
                                            displayedId,
                                            fav.name,
                                            fav.image,
                                            fav.category,
                                        )
                                    }.padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

private const val BYTES_PER_KB: Double = 1024.0
private const val BYTES_PER_MB: Double = 1024.0 * 1024.0
private const val BYTES_PER_GB: Double = 1024.0 * 1024.0 * 1024.0
private const val MILLIS_PER_SECOND_L: Long = 1000
private const val SECONDS_PER_MINUTE_L: Long = 60
private const val MINUTES_PER_HOUR_L: Long = 60
private const val RECORDING_TICK_MS: Long = 5_000
private const val MAX_CHANNEL_ROWS: Int = 40

private fun libraryToast(
    context: android.content.Context,
    message: String,
) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

/** Tamanho legível: 850 KB, 240 MB, 1,2 GB. */
private fun formatBytes(bytes: Long): String =
    when {
        bytes <= 0 -> "0 MB"
        bytes < BYTES_PER_MB -> "${"%.0f".format(bytes / BYTES_PER_KB)} KB"
        bytes < BYTES_PER_GB -> "${"%.0f".format(bytes / BYTES_PER_MB)} MB"
        else -> "${"%.1f".format(bytes / BYTES_PER_GB)} GB"
    }

/** Duração legível: 45min, 1h05, 2h30. */
private fun formatDurationMs(durationMs: Long): String {
    val totalMinutes = durationMs / MILLIS_PER_SECOND_L / SECONDS_PER_MINUTE_L
    val hours = totalMinutes / MINUTES_PER_HOUR_L
    val minutes = totalMinutes % MINUTES_PER_HOUR_L
    return if (hours > 0) "${hours}h${"%02d".format(minutes)}" else "${minutes}min"
}

private fun fmtDayTime(epochMs: Long): String = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(epochMs))

/**
 * Downloads: progresso com tamanho, assistir OFFLINE do arquivo local,
 * cancelar, baixar de novo (retoma de onde parou) e apagar — nenhum botão
 * morto, todo estado tem a ação certa.
 */
@Composable
fun DownloadsScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
) {
    val context = LocalContext.current
    val db = remember { (context.applicationContext as XProApp).db }
    val scope = rememberCoroutineScope()
    val downloads by db.downloads().observeAll().collectAsState(initial = emptyList())
    var pendingDelete by remember { mutableStateOf<DownloadEntity?>(null) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = {
                playerVm.stopAndClear()
                appVm.logout()
            },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "") { screen -> appVm.navigateToTab(screen) }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "⬇ Downloads",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f),
            )
            V41Button("← Voltar") { appVm.backOneStep() }
        }
        if (downloads.isEmpty()) {
            Text(
                "Nenhum download. Baixe um filme ou episódio pelo botão Baixar no detalhe.",
                color = XProTextDim,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(downloads, key = { it.downloadKey }) { dl ->
                    DownloadRow(
                        download = dl,
                        onPlay = {
                            val path = dl.localPath
                            if (path != null && File(path).exists()) {
                                playerVm.playFullscreen(
                                    context,
                                    NowPlaying(
                                        url = Uri.fromFile(File(path)).toString(),
                                        title = dl.name,
                                        kind = if (dl.kind == "episode") "episode" else "movie",
                                        itemId = dl.itemId,
                                        image = dl.image,
                                        accountKey = dl.accountKey,
                                        originalId =
                                            catalogVm
                                                .originOfDisplayed(dl.kind, dl.itemId)
                                                ?.second ?: dl.itemId,
                                    ),
                                )
                            } else {
                                libraryToast(context, "O arquivo deste download não está mais no aparelho.")
                            }
                        },
                        onCancel = {
                            DownloadWorker.cancel(context, dl.downloadKey)
                            scope.launch {
                                db.downloads().upsert(dl.copy(status = DownloadWorker.STATUS_CANCELLED))
                            }
                            libraryToast(context, "Download cancelado. Dá pra retomar depois.")
                        },
                        onRetry = {
                            scope.launch {
                                val queued = dl.copy(status = DownloadWorker.STATUS_QUEUED)
                                db.downloads().upsert(queued)
                                DownloadWorker.enqueue(context, queued)
                            }
                            libraryToast(context, "⬇ Baixando de novo (retoma de onde parou)…")
                        },
                        onDelete = { pendingDelete = dl },
                    )
                }
            }
        }
    }
    pendingDelete?.let { dl ->
        ConfirmDeleteDialog(
            title = "Apagar download?",
            text = "\"${dl.name}\" e o arquivo baixado serão apagados do aparelho.",
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                scope.launch {
                    DownloadWorker.cancel(context, dl.downloadKey)
                    dl.localPath?.let { runCatching { File(it).delete() } }
                    val dir = DownloadWorker.downloadsDir(context)
                    runCatching { File(dir, DownloadWorker.fileNameFor(dl)).delete() }
                    runCatching { File(dir, DownloadWorker.fileNameFor(dl) + ".part").delete() }
                    db.downloads().delete(dl)
                }
                libraryToast(context, "Download apagado.")
            },
        )
    }
}

/** Fileira de um download: estado, progresso/tamanho e as ações do estado. */
@Composable
private fun DownloadRow(
    download: DownloadEntity,
    onPlay: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    val statusLabel =
        when (download.status) {
            DownloadWorker.STATUS_DONE -> "✅ Pronto pra assistir offline"
            DownloadWorker.STATUS_RUNNING -> "⬇ Baixando…"
            DownloadWorker.STATUS_QUEUED -> "⏳ Na fila"
            DownloadWorker.STATUS_CANCELLED -> "⏸ Cancelado (dá pra retomar)"
            else -> "⚠️ Falhou (dá pra tentar de novo)"
        }
    val sizeLabel =
        when {
            download.totalBytes > 0 ->
                "${formatBytes(download.downloadedBytes)} de ${formatBytes(download.totalBytes)}" +
                    " (${download.downloadedBytes * 100 / download.totalBytes}%)"
            download.downloadedBytes > 0 -> formatBytes(download.downloadedBytes)
            else -> ""
        }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, XProBorder, RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(download.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(
            if (sizeLabel.isEmpty()) statusLabel else "$statusLabel • $sizeLabel",
            color = XProTextDim,
            fontSize = 12.sp,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (download.status == DownloadWorker.STATUS_DONE) {
                item { V41Button("▶ Assistir", red = true) { onPlay() } }
            }
            if (download.status == DownloadWorker.STATUS_RUNNING || download.status == DownloadWorker.STATUS_QUEUED) {
                item { V41Button("⏹ Cancelar") { onCancel() } }
            }
            if (download.status == DownloadWorker.STATUS_FAILED || download.status == DownloadWorker.STATUS_CANCELLED) {
                item { V41Button("⬇ Baixar de novo", red = true) { onRetry() } }
            }
            item { V41Button("🗑 Apagar") { onDelete() } }
        }
    }
}

/**
 * GRAVAÇÕES de verdade: gravar um canal agora (duração escolhida ou até
 * parar), agendadas pelo guia (com margem), gravando com parar, prontas
 * com assistir/excluir, lembretes e falhas com o motivo — tudo funcionando.
 */
@Suppress("CyclomaticComplexMethod") // uma seção por estado da gravação, todas na mesma tela
@Composable
fun RecordingsScreen(appVm: AppViewModel) {
    val context = LocalContext.current
    val db = remember { (context.applicationContext as XProApp).db }
    val scope = rememberCoroutineScope()
    val playerVm: PlayerViewModel = viewModel()
    val catalogVm: CatalogViewModel = viewModel()
    val session =
        appVm.uiState
            .collectAsState()
            .value.session
    val recordings by db.recordings().observeAll().collectAsState(initial = emptyList())
    val liveState by catalogVm.live.collectAsState()
    var query by remember { mutableStateOf("") }
    var durationMin by remember { mutableIntStateOf(60) }
    var pendingDelete by remember { mutableStateOf<RecordingEntity?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val notificationPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val adultGate = rememberAdultGate()
    val xpro = remember { context.applicationContext as XProApp }

    LaunchedEffect(session) {
        if (session != null) catalogVm.loadLive(session)
    }
    LaunchedEffect(Unit) {
        runCatching { RecordingManager.reconcile(context) }
        while (true) {
            delay(RECORDING_TICK_MS)
            tick++
        }
    }

    val channels =
        remember(liveState.items, query) {
            val filtered =
                if (query.isBlank()) {
                    liveState.items
                } else {
                    liveState.items.filter { it.name.contains(query.trim(), ignoreCase = true) }
                }
            filtered.take(MAX_CHANNEL_ROWS)
        }
    val recordingNow = recordings.filter { it.status == RecordingManager.STATUS_RECORDING }
    val scheduled =
        recordings
            .filter { it.status == RecordingManager.STATUS_SCHEDULED }
            .sortedBy { it.effectiveStartMs }
    val reminders =
        recordings
            .filter { it.status == RecordingManager.STATUS_REMINDER }
            .sortedBy { it.startMs }
    val ready =
        recordings
            .filter { it.status == RecordingManager.STATUS_DONE }
            .sortedByDescending { it.effectiveStartMs }
    val failed =
        recordings
            .filter { it.status == RecordingManager.STATUS_FAILED }
            .sortedByDescending { it.effectiveStartMs }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = {
                playerVm.stopAndClear()
                appVm.logout()
            },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "") { screen -> appVm.navigateToTab(screen) }
        AdultPinDialog(adultGate)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "⏺ Gravações",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f),
            )
            V41Button("← Voltar") { appVm.backOneStep() }
        }
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                RecordNowHeader(
                    hasSession = session != null,
                    query = query,
                    onQueryChange = { query = it },
                    durationMin = durationMin,
                    onDurationChange = { durationMin = it },
                    channelCount = liveState.items.size,
                )
            }
            if (session != null) {
                items(channels, key = { it.streamId }) { channel ->
                    RecordChannelRow(
                        channelName = TitleCleaner.clean(channel.name),
                        onRecord = {
                            scope.launch {
                                adultGate.guard(xpro, channel.name) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        runCatching {
                                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }
                                    scope.launch {
                                        val resolvedUrl = catalogVm.resolveLivePlayUrl(session, channel) ?: ""
                                        val id =
                                            RecordingManager.startNow(
                                                context = context,
                                                channel =
                                                    RecordingManager.Channel(
                                                        accountKey = channel.accountKey.ifBlank { session.accountKey },
                                                        channelId = channel.sourceId.toString(),
                                                        channelName = TitleCleaner.clean(channel.name),
                                                        sourceUrl = resolvedUrl,
                                                        image = channel.streamIcon,
                                                    ),
                                                durationMin = durationMin,
                                                programmeTitle = TitleCleaner.clean(channel.name),
                                            )
                                        libraryToast(
                                            context,
                                            when {
                                                id <= 0 -> "Não deu pra começar a gravação."
                                                durationMin <= 0 -> "⏺ Gravando até você parar."
                                                else -> "⏺ Gravando por ${formatDurationMs(durationMin * 60_000L)}."
                                            },
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
                if (channels.isEmpty()) {
                    item {
                        Text(
                            if (liveState.loading) {
                                "Carregando canais…"
                            } else {
                                "Nenhum canal encontrado pra gravar."
                            },
                            color = XProTextDim,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
            if (recordingNow.isNotEmpty()) {
                item { LibrarySectionTitle("🔴 Gravando agora") }
                items(recordingNow, key = { it.id }) { rec ->
                    RecordingRow(rec, tick, playerVm, onDelete = { pendingDelete = rec })
                }
            }
            if (scheduled.isNotEmpty()) {
                item { LibrarySectionTitle("⏺ Agendadas") }
                items(scheduled, key = { it.id }) { rec ->
                    RecordingRow(rec, tick, playerVm, onDelete = { pendingDelete = rec })
                }
            }
            if (reminders.isNotEmpty()) {
                item { LibrarySectionTitle("🔔 Lembretes") }
                items(reminders, key = { it.id }) { rec ->
                    RecordingRow(rec, tick, playerVm, onDelete = { pendingDelete = rec })
                }
            }
            if (ready.isNotEmpty()) {
                item { LibrarySectionTitle("✅ Prontas pra assistir") }
                items(ready, key = { it.id }) { rec ->
                    RecordingRow(rec, tick, playerVm, onDelete = { pendingDelete = rec })
                }
            }
            if (failed.isNotEmpty()) {
                item { LibrarySectionTitle("⚠️ Não deram certo") }
                items(failed, key = { it.id }) { rec ->
                    RecordingRow(rec, tick, playerVm, onDelete = { pendingDelete = rec })
                }
            }
            if (recordings.isEmpty()) {
                item {
                    Text(
                        "Nenhuma gravação ainda. Grave um canal aqui em cima ou agende pelo 📅 Guia.",
                        color = XProTextDim,
                        fontSize = 13.sp,
                    )
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
    pendingDelete?.let { rec ->
        ConfirmDeleteDialog(
            title = "Apagar gravação?",
            text = "\"${rec.programmeTitle ?: rec.channelName}\" e o arquivo gravado serão apagados do aparelho.",
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                scope.launch { RecordingManager.deleteRecording(context, rec.id) }
                libraryToast(context, "Gravação apagada.")
            },
        )
    }
}

/** Confirmação de apagar (download/gravação): apagar é de verdade, então confirma. */
@Composable
private fun ConfirmDeleteDialog(
    title: String,
    text: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = onConfirm) { Text("Apagar") }
        },
        dismissButton = {
            TextButton(modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(50)), onClick = onDismiss) { Text("Voltar") }
        },
    )
}

/** Fileira de canal do "gravar agora": nome + botão que grava de verdade. */
@Composable
private fun RecordChannelRow(
    channelName: String,
    onRecord: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            channelName,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        V41Button("⏺ Gravar", red = true) { onRecord() }
    }
}

/** Título de seção da biblioteca. */
@Composable
private fun LibrarySectionTitle(title: String) {
    Text(
        title,
        color = Color.White,
        fontSize = 16.sp,
        fontWeight = FontWeight.Black,
        modifier = Modifier.padding(top = 10.dp),
    )
}

/** Cabeçalho "gravar agora": busca do canal + duração escolhida. */
@Composable
private fun RecordNowHeader(
    hasSession: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    durationMin: Int,
    onDurationChange: (Int) -> Unit,
    channelCount: Int,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LibrarySectionTitle("⏺ Gravar um canal agora")
        if (!hasSession) {
            Text(
                "Entre numa conta pra gravar um canal. As gravações já feitas ficam aqui embaixo.",
                color = XProTextDim,
                fontSize = 13.sp,
            )
            return@Column
        }
        Text(
            "Escolha a duração e toque em ⏺ Gravar no canal. Se o seu plano é de 1 tela, " +
                "gravar enquanto assiste pode ser recusado pelo servidor.",
            color = XProTextDim,
            fontSize = 12.sp,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf(30 to "30min", 60 to "1 hora", 120 to "2 horas", 0 to "Até parar")) { (minutes, label) ->
                V41Button(label, red = durationMin == minutes) { onDurationChange(minutes) }
            }
        }
        SearchFieldV41(value = query, onChange = onQueryChange, modifier = Modifier.fillMaxWidth())
        if (channelCount > MAX_CHANNEL_ROWS && query.isBlank()) {
            Text(
                "Mostrando os primeiros $MAX_CHANNEL_ROWS de $channelCount canais — busque pelo nome.",
                color = XProTextDim,
                fontSize = 12.sp,
            )
        }
    }
}

/** Fileira de uma gravação/lembrete: estado, horário, tamanho/duração e ações. */
@Composable
private fun RecordingRow(
    recording: RecordingEntity,
    tick: Int,
    playerVm: PlayerViewModel,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = recording.programmeTitle?.takeIf { it.isNotBlank() } ?: recording.channelName
    val finalFile = RecordingManager.finalFile(context, recording)
    val partialFile = RecordingManager.partialFile(context, recording)
    // tick força reler o tamanho do arquivo enquanto grava (a cada 5s).
    val sizeBytes =
        remember(recording.id, recording.status, tick) {
            when {
                recording.status == RecordingManager.STATUS_RECORDING && partialFile.exists() -> partialFile.length()
                finalFile.exists() -> finalFile.length()
                else -> recording.sizeBytes
            }
        }
    val statusLabel =
        when (recording.status) {
            RecordingManager.STATUS_RECORDING -> {
                val elapsed = System.currentTimeMillis() - recording.effectiveStartMs
                "🔴 Gravando • ${formatDurationMs(elapsed)} • ${formatBytes(sizeBytes)}"
            }
            RecordingManager.STATUS_SCHEDULED -> {
                val marginNote = if (recording.marginMin > 0) " (margem ${recording.marginMin}min)" else ""
                "⏺ Começa ${fmtDayTime(recording.effectiveStartMs)}$marginNote"
            }
            RecordingManager.STATUS_REMINDER -> "🔔 Avisa ${fmtDayTime(recording.startMs)}"
            RecordingManager.STATUS_DONE ->
                "✅ ${formatDurationMs(recording.durationMs)} • ${formatBytes(sizeBytes)} • ${fmtDayTime(recording.effectiveStartMs)}"
            else -> "⚠️ ${recording.errorMessage ?: "Não foi possível gravar."}"
        }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, XProBorder, RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text("${recording.channelName} • $statusLabel", color = XProTextDim, fontSize = 12.sp)
        if (recording.status == RecordingManager.STATUS_DONE && !recording.errorMessage.isNullOrBlank()) {
            Text(recording.errorMessage, color = XProTextDim, fontSize = 12.sp)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (recording.status) {
                RecordingManager.STATUS_RECORDING ->
                    item {
                        V41Button("⏹ Parar e guardar", red = true) {
                            RecordingManager.stopRecording(context, recording.id)
                            libraryToast(context, "⏹ Parando… o trecho gravado fica aqui.")
                        }
                    }
                RecordingManager.STATUS_SCHEDULED ->
                    item {
                        V41Button("✕ Cancelar agendamento") {
                            scope.launch { RecordingManager.cancelScheduled(context, recording.id) }
                            libraryToast(context, "Agendamento cancelado.")
                        }
                    }
                RecordingManager.STATUS_REMINDER ->
                    item {
                        V41Button("✕ Cancelar lembrete") {
                            scope.launch { RecordingManager.cancelScheduled(context, recording.id) }
                            libraryToast(context, "Lembrete cancelado.")
                        }
                    }
                RecordingManager.STATUS_DONE ->
                    item {
                        V41Button("▶ Assistir", red = true) {
                            if (finalFile.exists()) {
                                playerVm.playFullscreen(
                                    context,
                                    NowPlaying(
                                        url = Uri.fromFile(finalFile).toString(),
                                        title = title,
                                        kind = "recording",
                                        itemId = "rec-${recording.id}",
                                        image = recording.image,
                                    ),
                                )
                            } else {
                                libraryToast(context, "O arquivo desta gravação não está mais no aparelho.")
                            }
                        }
                    }
                else -> {
                    if (recording.effectiveStopMs > System.currentTimeMillis()) {
                        item {
                            V41Button("↻ Tentar de novo", red = true) {
                                scope.launch {
                                    val ok = RecordingManager.retryRecording(context, recording.id)
                                    libraryToast(
                                        context,
                                        if (ok) "⏺ Gravação reagendada." else "O horário já passou.",
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (recording.status != RecordingManager.STATUS_RECORDING) {
                item { V41Button("🗑 Apagar") { onDelete() } }
            }
        }
    }
}
