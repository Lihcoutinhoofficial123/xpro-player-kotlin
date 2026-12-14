package com.streamplayer.app.feature.series

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.AppHeader
import com.streamplayer.app.designsystem.CategoryColumn
import com.streamplayer.app.designsystem.CategoryEntry
import com.streamplayer.app.designsystem.CoverPrefetch
import com.streamplayer.app.designsystem.PosterCard
import com.streamplayer.app.designsystem.PosterGrid
import com.streamplayer.app.designsystem.SearchFieldV41
import com.streamplayer.app.designsystem.SectionNav
import com.streamplayer.app.designsystem.V41Button
import com.streamplayer.app.designsystem.XProBorder
import com.streamplayer.app.designsystem.XProTextDim
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.integrations.DownloadWorker
import com.streamplayer.app.integrations.SeriesItemDto
import com.streamplayer.app.integrations.db.DownloadEntity
import com.streamplayer.app.ui.AdultPinDialog
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.HorizontalToggleButton
import com.streamplayer.app.ui.NowPlaying
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.app.ui.TmdbUi
import com.streamplayer.app.ui.guard
import com.streamplayer.app.ui.posterGridColumns
import com.streamplayer.app.ui.rememberAdultGate
import com.streamplayer.app.ui.rememberIsTv
import com.streamplayer.app.ui.rememberTvLayout
import com.streamplayer.core.CoverSizing
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.launch

/**
 * SÉRIES NO MOLDE DO APP ATUAL (v41 .split.vod-side) — mesma casca e mesma
 * grade dos Filmes: categorias SEMPRE na coluna lateral e grade
 * .poster-card ao lado (retrato 31% + 2 colunas; paisagem 30% + 4; larga
 * ≥1100: 24% + 4, gap 14). Subtítulo do cartão = categoria, como no v41.
 */
@Suppress("CyclomaticComplexMethod") // casca de layout celular × TV × retrato
@Composable
fun SeriesScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    val session =
        appVm.uiState
            .collectAsState()
            .value.session ?: return
    val state by catalogVm.series.collectAsState()
    val query by catalogVm.seriesQuery.collectAsState()

    LaunchedEffect(session) { catalogVm.loadSeries(session) }

    // Contagem e filtro fora da main thread, numa passada (v2.2).
    val catEntries by androidx.compose.runtime.produceState<List<CategoryEntry>>(
        initialValue = emptyList(),
        state.categories,
        state.items,
    ) {
        value =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val counts =
                    com.streamplayer.core.CatalogFilter
                        .categoryCounts(state.items) { it.categoryId }
                listOf(CategoryEntry(null, "Todas", state.items.size)) +
                    state.categories.map { cat ->
                        CategoryEntry(cat.categoryId, cat.categoryName, counts[cat.categoryId] ?: 0)
                    }
            }
    }
    val filtered by androidx.compose.runtime.produceState<List<SeriesItemDto>>(
        initialValue = emptyList(),
        state.items,
        state.selectedCategory,
        query,
    ) {
        if (query.isNotEmpty()) kotlinx.coroutines.delay(150)
        value =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.streamplayer.core.CatalogFilter
                    .filter(state.items, state.selectedCategory, query, { it.categoryId }, { it.name })
            }
    }
    val categoryNames = remember(state.categories) { state.categories.associate { it.categoryId to it.categoryName } }
    val catTitle = categoryNames[state.selectedCategory] ?: "Capas"

    val tv = rememberTvLayout()
    // Celular (v2.6, igual ao Cordova): abrir categoria some com as
    // categorias e ficam só as capas; Voltar traz as categorias.
    // Na TV as categorias ficam sempre.
    val isTv = rememberIsTv()
    var categoriesHidden by remember { mutableStateOf(false) }
    BackHandler(enabled = categoriesHidden) { categoriesHidden = false }
    val adultGate = rememberAdultGate()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val xpro = remember { context.applicationContext as XProApp }

    fun onCategorySelect(id: String?) {
        val catName = state.categories.firstOrNull { it.categoryId == id }?.categoryName
        scope.launch {
            adultGate.guard(xpro, catName) {
                catalogVm.selectSeriesCategory(id)
                if (!isTv) categoriesHidden = true
            }
        }
    }

    fun onOpenSeries(show: SeriesItemDto) {
        val catName = categoryNames[show.categoryId]
        scope.launch {
            adultGate.guard(xpro, catName ?: show.name) {
                appVm.navigateTo(Screen.SeriesDetail(show.seriesId.toString(), show.name, show.cover))
            }
        }
    }

    AdultPinDialog(adultGate)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = { appVm.logout() },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "series") { screen -> if (screen != Screen.Series) appVm.navigateToTab(screen) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SearchFieldV41(value = query, onChange = { catalogVm.seriesQuery.value = it }, modifier = Modifier.weight(1f))
            HorizontalToggleButton(modifier = Modifier.padding(end = 8.dp))
        }
        if (categoriesHidden) {
            // Celular com categoria aberta: só as capas (v2.6).
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "← Categorias",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .tvFocusClickable { categoriesHidden = false }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            SeriesPosterPane(
                columns = posterGridColumns(tv.widthDp, wide = tv.wide),
                catTitle = catTitle,
                loading = state.loading,
                error = state.error,
                items = filtered,
                categoryNames = categoryNames,
                onOpen = { onOpenSeries(it) },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (tv.wide) {
            // TV/paisagem: coluna de categorias LATERAL (24%) + grade fluida.
            Row(Modifier.fillMaxSize()) {
                CategoryColumn(
                    header = "Séries",
                    entries = catEntries,
                    selectedId = state.selectedCategory,
                    onSelect = { onCategorySelect(it) },
                    modifier = Modifier.weight(0.24f).fillMaxHeight(),
                    totalCount = state.items.size,
                )
                SeriesPosterPane(
                    columns = posterGridColumns(tv.widthDp, wide = true),
                    catTitle = catTitle,
                    loading = state.loading,
                    error = state.error,
                    items = filtered,
                    categoryNames = categoryNames,
                    onOpen = { onOpenSeries(it) },
                    modifier = Modifier.weight(0.76f).fillMaxHeight(),
                )
            }
        } else {
            // Retrato estreito: categorias em faixa no topo, grade embaixo.
            LazyRow(
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(catEntries, key = { it.id ?: "all" }) { entry ->
                    val selected = entry.id == state.selectedCategory
                    Text(
                        "${entry.name} (${entry.count})",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                ).tvFocusClickable { onCategorySelect(entry.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            SeriesPosterPane(
                columns = posterGridColumns(tv.widthDp, wide = false),
                catTitle = catTitle,
                loading = state.loading,
                error = state.error,
                items = filtered,
                categoryNames = categoryNames,
                onOpen = { onOpenSeries(it) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Painel da grade de séries (título da categoria + estados + grade .poster-card). */
@Composable
private fun SeriesPosterPane(
    columns: Int,
    catTitle: String,
    loading: Boolean,
    error: String?,
    items: List<SeriesItemDto>,
    categoryNames: Map<String, String>,
    onOpen: (SeriesItemDto) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(catTitle, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.weight(1f))
            Text(items.size.toString(), color = XProTextDim, fontSize = 12.sp)
        }
        when {
            loading && items.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            error != null && items.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
            else ->
                PosterGrid(
                    items = items,
                    columns = columns,
                    key = { it.seriesId },
                    coverUrl = { it.cover },
                    modifier = Modifier.fillMaxSize(),
                ) { show, coverWidthPx ->
                    PosterCard(
                        title = show.name,
                        image = show.cover,
                        subtitle = categoryNames[show.categoryId],
                        framed = true,
                        coverWidthPx = coverWidthPx,
                    ) {
                        onOpen(show)
                    }
                }
        }
    }
}

/**
 * DETALHE DA SÉRIE NO MOLDE DO V41 (.det-wrap): "← Voltar"; painel com capa
 * 96×136 + selos/título/sinopse; player pequeno 16:9 quando um episódio está
 * tocando; painel "Temporadas e Episódios" com os botões de temporada em
 * linha e a lista de episódios logo abaixo (trocar de temporada troca a
 * lista na hora, como no app atual).
 * Episódios carregam RÁPIDO: o cache aparece na hora e o servidor atualiza
 * atrás. Episódio abre DIRETO em tela cheia; ao voltar, segue no pequeno.
 */
@Composable
fun SeriesDetailScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
    screen: Screen.SeriesDetail,
) {
    val session =
        appVm.uiState
            .collectAsState()
            .value.session ?: return
    val detail by catalogVm.seriesDetail.collectAsState()
    val seriesState by catalogVm.series.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCast by remember(screen.seriesId) { mutableStateOf(false) }
    val favorites by remember(session) { catalogVm.favoritesFlow(session) }
        .collectAsState(initial = emptyList())
    val isFav =
        favorites.any {
            it.kind == "series" &&
                catalogVm.displayedIdFor(it.accountKey, "series", it.itemId) == screen.seriesId
        }

    LaunchedEffect(screen.seriesId) {
        catalogVm.openSeries(session, screen.seriesId)
    }

    val info = detail.info
    val seasonKeys: List<String> =
        remember(detail) {
            val fromServer =
                info
                    ?.episodes
                    ?.keys
                    ?.toList()
                    .orEmpty()
            val fromCache =
                detail.cachedSeasons
                    ?.keys
                    ?.toList()
                    .orEmpty()
            (fromServer + fromCache).distinct().sortedBy { it.toIntOrNull() ?: 0 }
        }
    val selectedSeason = detail.selectedSeason ?: seasonKeys.firstOrNull()
    val displayName = TitleCleaner.clean(info?.info?.name ?: screen.name)

    // Nota + trailer do TMDB (busca pelo título limpo).
    var tmdb by remember(screen.seriesId) { mutableStateOf<TmdbUi.Details?>(null) }
    LaunchedEffect(displayName) {
        if (displayName.isNotBlank()) tmdb = TmdbUi.details(displayName, isSeries = true)
    }

    // Continuar: episódio em andamento DESTA série (toca direto na posição).
    val resume by remember(session) { catalogVm.resumeFlow(session) }.collectAsState(initial = emptyList())
    val continueItem =
        resume.firstOrNull {
            it.kind == "episode" &&
                it.seriesId?.let { sid -> catalogVm.displayedIdFor(it.accountKey, "series", sid) } ==
                screen.seriesId
        }

    // Relacionados: outras séries da mesma categoria.
    val myCategoryId = seriesState.items.firstOrNull { it.seriesId.toString() == screen.seriesId }?.categoryId
    val related =
        remember(seriesState.items, myCategoryId) {
            if (myCategoryId == null) {
                emptyList()
            } else {
                seriesState.items
                    .filter { it.categoryId == myCategoryId && it.seriesId.toString() != screen.seriesId }
                    .take(12)
            }
        }

    /** Toca um episódio do servidor em tela cheia (com próximo automático). */
    fun playServerEpisode(
        episodes: List<com.streamplayer.app.integrations.SeriesInfoResponse.EpisodeDto>,
        idx: Int,
        startMs: Long = 0L,
    ) {
        val ep = episodes.getOrNull(idx) ?: return

        fun npOf(e: com.streamplayer.app.integrations.SeriesInfoResponse.EpisodeDto) =
            NowPlaying(
                url = catalogVm.episodeUrl(session, e),
                title = "$displayName — ${e.title}",
                kind = "episode",
                itemId = e.id,
                seriesId = screen.seriesId,
                image = screen.image,
            )
        // Próximo RELATIVO ao episódio atual (itemId do nowPlaying + 1),
        // não ao índice do toque; toque manual reseta a guarda.
        com.streamplayer.app.feature.player.PlayerHolder
            .resetAutoNextGuard()
        com.streamplayer.app.feature.player.PlayerHolder.nextEpisodeProvider = {
            val currentId =
                com.streamplayer.app.feature.player.PlayerHolder.nowPlaying
                    ?.itemId
            val currentIdx = episodes.indexOfFirst { it.id == currentId }
            if (currentIdx < 0) null else episodes.getOrNull(currentIdx + 1)?.let { npOf(it) }
        }
        // Pré-resolve o próximo (Stalker): o automático/manual da tela
        // cheia é síncrono e precisa da URL pronta.
        episodes.getOrNull(idx + 1)?.let { next ->
            if (catalogVm.episodeUrl(session, next).isEmpty()) {
                scope.launch { runCatching { catalogVm.resolveEpisodePlayUrl(session, next) } }
            }
        }
        if (startMs > 0) {
            playerVm.playResolving(npOf(ep), startPositionMs = startMs, fullscreenContext = context) {
                catalogVm.resolveEpisodePlayUrl(session, ep)
            }
        } else {
            scope.launch {
                val pos = catalogVm.resumeFor(session, "episode", ep.id)?.positionMs ?: 0L
                playerVm.playResolving(npOf(ep), startPositionMs = pos, fullscreenContext = context) {
                    catalogVm.resolveEpisodePlayUrl(session, ep)
                }
            }
        }
    }

    /** Baixa um episódio (Downloads existente, via WorkManager). */
    fun downloadEpisode(
        title: String,
        itemId: String,
        url: String,
    ) {
        scope.launch {
            if (url.isEmpty()) {
                android.widget.Toast
                    .makeText(context, "Não consegui baixar este episódio nesta lista.", android.widget.Toast.LENGTH_SHORT)
                    .show()
                return@launch
            }
            val db = (context.applicationContext as XProApp).db
            val key = "episode_${session.accountKey}_$itemId"
            val existing = db.downloads().getByKey(key)
            if (existing != null &&
                existing.status != DownloadWorker.STATUS_FAILED &&
                existing.status != DownloadWorker.STATUS_CANCELLED
            ) {
                android.widget.Toast
                    .makeText(
                        context,
                        if (existing.status == DownloadWorker.STATUS_DONE) {
                            "Este episódio já está baixado (veja em Downloads)."
                        } else {
                            "Este episódio já está baixando (veja em Downloads)."
                        },
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                return@launch
            }
            val entity =
                DownloadEntity(
                    downloadKey = key,
                    accountKey = session.accountKey,
                    kind = "episode",
                    itemId = itemId,
                    name = "$displayName — $title",
                    image = screen.image,
                    sourceUrl = url,
                    localPath = null,
                )
            db.downloads().upsert(entity)
            DownloadWorker.enqueue(context, entity)
            android.widget.Toast
                .makeText(context, "⬇ Baixando — acompanhe em Downloads.", android.widget.Toast.LENGTH_SHORT)
                .show()
        }
    }

    // PLAYER PEQUENO DO DETALHE: o episódio abre em tela cheia e, ao voltar,
    // SEGUE tocando aqui. Sair do detalhe de vez para o vídeo.
    val nowPlaying by playerVm.nowPlaying.collectAsState()
    val fullscreenOpen by com.streamplayer.app.feature.player.PlayerHolder.fullscreenOpenFlow
        .collectAsState()
    val playingHere = nowPlaying?.kind == "episode" && nowPlaying?.seriesId == screen.seriesId
    androidx.compose.runtime.DisposableEffect(screen.seriesId) {
        onDispose {
            val np = playerVm.nowPlaying.value
            val mine = np != null && np.kind == "episode" && np.seriesId == screen.seriesId
            if (mine && !com.streamplayer.app.feature.player.PlayerHolder.fullscreenOpen) {
                playerVm.stopAndClear()
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "← Voltar",
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.tvFocusClickable { appVm.backOneStep() }.padding(4.dp),
        )
        // Painel principal (.panel)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .width(96.dp)
                        .height(136.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xFF111116))
                        .border(1.dp, XProBorder, RoundedCornerShape(7.dp)),
                ) {
                    if (!screen.image.isNullOrEmpty()) {
                        AsyncImage(
                            model =
                                remember(screen.image) {
                                    coil.request.ImageRequest
                                        .Builder(context)
                                        .data(screen.image)
                                        // Bucket do slot 96×136dp (×3): nunca baixa 'original' de MBs.
                                        .size(288, 408)
                                        .crossfade(true)
                                        .build()
                                },
                            contentDescription = screen.name,
                            contentScale = ContentScale.Crop,
                            placeholder =
                                androidx.compose.ui.graphics.painter
                                    .ColorPainter(Color(0xFF111116)),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        info
                            ?.info
                            ?.genre
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { g -> item { SeriesBadge(g) } }
                        info
                            ?.info
                            ?.releaseDate
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { y -> item { SeriesBadge(y.take(4)) } }
                        info
                            ?.info
                            ?.rating
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { r -> item { SeriesBadge("★ $r") } }
                        tmdb?.rating?.let { r -> item { SeriesBadge("TMDB ★ ${"%.1f".format(r)}") } }
                    }
                    Text(displayName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    info?.info?.plot?.let {
                        Text(it, color = Color(0xFFD4D4D8), fontSize = 12.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    // Assistir: primeiro episódio da primeira temporada.
                    V41Button("▶ Assistir", white = true) {
                        val firstSeason = seasonKeys.firstOrNull()
                        val episodes = firstSeason?.let { info?.episodes?.get(it) }.orEmpty()
                        if (episodes.isNotEmpty()) {
                            playServerEpisode(episodes, 0)
                        } else {
                            val cached = firstSeason?.let { detail.cachedSeasons?.get(it) }.orEmpty()
                            cached.firstOrNull()?.let { ep ->
                                com.streamplayer.app.feature.player.PlayerHolder
                                    .resetAutoNextGuard()
                                playerVm.playFullscreen(
                                    context,
                                    NowPlaying(ep.url, "$displayName — ${ep.name}", "episode", ep.url, seriesId = screen.seriesId, image = screen.image),
                                    0,
                                )
                            }
                        }
                    }
                }
                if (continueItem != null) {
                    item {
                        // Continuar: o episódio em andamento, direto na posição.
                        V41Button("▶ Continuar", red = true) {
                            com.streamplayer.app.feature.player.PlayerHolder
                                .resetAutoNextGuard()
                            val item = continueItem
                            playerVm.playResolving(
                                NowPlaying(
                                    url = "",
                                    title = item.name,
                                    kind = "episode",
                                    itemId =
                                        catalogVm.displayedIdFor(
                                            item.accountKey,
                                            "episode",
                                            item.itemId,
                                        ),
                                    seriesId = screen.seriesId,
                                    image = screen.image,
                                    accountKey = item.accountKey,
                                    originalId = item.itemId,
                                ),
                                startPositionMs = item.positionMs,
                                fullscreenContext = context,
                            ) {
                                catalogVm.resolveResumePlayUrl(
                                    session,
                                    item.accountKey,
                                    "episode",
                                    item.itemId,
                                    item.seriesId,
                                )
                            }
                        }
                    }
                }
                tmdb?.trailerYoutubeKey?.let { trailerKey ->
                    item {
                        V41Button("🎬 Trailer") { TmdbUi.openTrailer(context, trailerKey) }
                    }
                }
                item {
                    V41Button(if (isFav) "⭐ Favoritar" else "☆ Favoritar") {
                        catalogVm.toggleFavorite(
                            session,
                            "series",
                            screen.seriesId,
                            displayName,
                            screen.image,
                            seriesState.categories.firstOrNull { it.categoryId == myCategoryId }?.categoryName,
                        )
                    }
                }
                item {
                    V41Button("📲 Externo") {
                        scope.launch {
                            val np = playerVm.nowPlaying.value
                            val firstEp =
                                seasonKeys.firstOrNull()?.let { info?.episodes?.get(it) }?.firstOrNull()
                            val (url, title) =
                                when {
                                    np != null && np.kind == "episode" && np.seriesId == screen.seriesId ->
                                        np.url to np.title
                                    firstEp != null ->
                                        (
                                            catalogVm.episodeUrl(session, firstEp).ifEmpty {
                                                catalogVm.resolveEpisodePlayUrl(session, firstEp) ?: ""
                                            }
                                        ) to "$displayName — ${firstEp.title}"
                                    else -> "" to displayName
                                }
                            if (url.isEmpty()) {
                                android.widget.Toast
                                    .makeText(context, "Nenhum episódio pronto pra abrir fora ainda.", android.widget.Toast.LENGTH_SHORT)
                                    .show()
                            } else {
                                com.streamplayer.app.feature.player.ExternalActions
                                    .openExternal(context, url, title)
                            }
                        }
                    }
                }
                item {
                    V41Button("📺 Transmitir") { showCast = true }
                }
            }
            com.streamplayer.app.feature.player
                .CastControlBar()
            if (showCast) {
                com.streamplayer.app.feature.player.CastDeviceDialog(
                    onDismiss = { showCast = false },
                    onMirrorFallback = {
                        showCast = false
                        com.streamplayer.app.feature.player.ExternalActions
                            .openCastSettings(context)
                    },
                )
            }
            // Elenco igual ao original (#castBox, dentro do painel, após os botões)
            com.streamplayer.app.feature.cast.CastPanel(
                cast =
                    info?.info?.cast
                        ?: seriesState.items.firstOrNull { it.seriesId.toString() == screen.seriesId }?.cast,
            ) { actor ->
                appVm.navigateTo(Screen.CastActor(actor))
            }
            if (detail.fromCache && detail.loading) {
                Text("Mostrando do cache — atualizando…", color = Color(0xFF7CFC9A), fontSize = 12.sp)
            }
            // Player pequeno do detalhe (#vboxVod, 16:9)
            if (playingHere) {
                EpisodeSmallPlayer(
                    playerVm = playerVm,
                    active = !fullscreenOpen,
                    onFullscreen = { playerVm.enterFullscreen(context) },
                )
            }
        }

        // Temporadas e Episódios (#serBox)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Temporadas e Episódios", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
            if (detail.loading && seasonKeys.isEmpty()) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            // Botões de temporada em linha (#seaRow)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(seasonKeys, key = { it }) { seasonKey ->
                    V41Button("Temporada $seasonKey", red = seasonKey == selectedSeason) {
                        catalogVm.selectSeason(seasonKey)
                    }
                }
            }
            // Lista de episódios da temporada (#epList)
            val season = selectedSeason ?: ""
            val serverEpisodes = info?.episodes?.get(season).orEmpty()
            val cachedEpisodes = detail.cachedSeasons?.get(season).orEmpty()
            val cleanName = displayName
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (serverEpisodes.isNotEmpty()) {
                    serverEpisodes.forEachIndexed { idx, ep ->
                        EpisodeRow(
                            title = ep.title.ifEmpty { "Episódio ${ep.episodeNum}" },
                            subtitle = ep.info?.plot ?: ep.info?.duration ?: "",
                            onDownload = {
                                scope.launch {
                                    val url =
                                        catalogVm.episodeUrl(session, ep).ifEmpty {
                                            catalogVm.resolveEpisodePlayUrl(session, ep) ?: ""
                                        }
                                    downloadEpisode(
                                        ep.title.ifEmpty { "Episódio ${ep.episodeNum}" },
                                        ep.id,
                                        url,
                                    )
                                }
                            },
                        ) {
                            fun npOf(e: com.streamplayer.app.integrations.SeriesInfoResponse.EpisodeDto) =
                                NowPlaying(
                                    url = catalogVm.episodeUrl(session, e),
                                    title = "$cleanName — ${e.title}",
                                    kind = "episode",
                                    itemId = e.id,
                                    seriesId = screen.seriesId,
                                    image = screen.image,
                                )
                            // Próximo RELATIVO ao episódio atual + guarda resetada no toque manual.
                            com.streamplayer.app.feature.player.PlayerHolder
                                .resetAutoNextGuard()
                            com.streamplayer.app.feature.player.PlayerHolder.nextEpisodeProvider = {
                                val currentId =
                                    com.streamplayer.app.feature.player.PlayerHolder.nowPlaying
                                        ?.itemId
                                val currentIdx = serverEpisodes.indexOfFirst { it.id == currentId }
                                if (currentIdx < 0) {
                                    null
                                } else {
                                    serverEpisodes.getOrNull(currentIdx + 1)?.let { npOf(it) }
                                }
                            }
                            serverEpisodes.getOrNull(idx + 1)?.let { next ->
                                if (catalogVm.episodeUrl(session, next).isEmpty()) {
                                    scope.launch {
                                        runCatching { catalogVm.resolveEpisodePlayUrl(session, next) }
                                    }
                                }
                            }
                            scope.launch {
                                val pos = catalogVm.resumeFor(session, "episode", ep.id)?.positionMs ?: 0L
                                playerVm.playResolving(
                                    npOf(ep),
                                    startPositionMs = pos,
                                    fullscreenContext = context,
                                ) { catalogVm.resolveEpisodePlayUrl(session, ep) }
                            }
                        }
                    }
                } else {
                    cachedEpisodes.forEachIndexed { idx, ep ->
                        EpisodeRow(
                            title = ep.name,
                            subtitle = "Do cache",
                            onDownload = { downloadEpisode(ep.name, ep.url, ep.url) },
                        ) {
                            fun npOf(e: com.streamplayer.core.SlimEpisode) =
                                NowPlaying(
                                    url = e.url,
                                    title = "$cleanName — ${e.name}",
                                    kind = "episode",
                                    itemId = e.url,
                                    seriesId = screen.seriesId,
                                    image = screen.image,
                                )
                            com.streamplayer.app.feature.player.PlayerHolder
                                .resetAutoNextGuard()
                            com.streamplayer.app.feature.player.PlayerHolder.nextEpisodeProvider = {
                                val currentId =
                                    com.streamplayer.app.feature.player.PlayerHolder.nowPlaying
                                        ?.itemId
                                val currentIdx = cachedEpisodes.indexOfFirst { it.url == currentId }
                                if (currentIdx < 0) {
                                    null
                                } else {
                                    cachedEpisodes.getOrNull(currentIdx + 1)?.let { npOf(it) }
                                }
                            }
                            scope.launch {
                                val pos = catalogVm.resumeFor(session, "episode", ep.url)?.positionMs ?: 0L
                                playerVm.playFullscreen(context, npOf(ep), pos)
                            }
                        }
                    }
                }
            }
            detail.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
        }

        // Relacionados da categoria + pré-busca na largura real do cartão
        // (104dp × densidade — antes 312px fixos desencontravam o bucket).
        val relatedDensity = androidx.compose.ui.platform.LocalDensity.current.density
        val relatedCoverPx = CoverSizing.rowCardImageWidthPx(104, relatedDensity)
        LaunchedEffect(related, relatedCoverPx) {
            val urls = related.mapNotNull { it.cover }
            if (urls.isNotEmpty()) CoverPrefetch.prefetch(context, urls, relatedCoverPx)
        }
        if (related.isNotEmpty()) {
            Text("Séries relacionadas", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(related, key = { it.seriesId }) { show ->
                    PosterCard(title = show.name, image = show.cover, modifier = Modifier.width(104.dp), coverWidthPx = relatedCoverPx) {
                        appVm.navigateTo(Screen.SeriesDetail(show.seriesId.toString(), show.name, show.cover))
                    }
                }
            }
        }
    }
}

/** Selo .bdg do v41: fundo #272736, raio 4px, texto 10sp 800. */
@Composable
private fun SeriesBadge(text: String) {
    Text(
        text,
        color = Color.White,
        fontSize = 10.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier =
            Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF272736))
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Linha de episódio .item-btn do v41: fundo --cd, borda --bd, raio 7px. */
@Composable
private fun EpisodeRow(
    title: String,
    subtitle: String,
    onDownload: () -> Unit,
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
        Text("▶", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, color = XProTextDim, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        // Baixar episódio (Downloads existente) — botão próprio, sem
        // disparar o play da linha.
        Text(
            "⬇ Baixar",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier =
                Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .tvFocusClickable(shape = RoundedCornerShape(7.dp)) { onDownload() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

/** Player pequeno do detalhe da série (#vboxVod, 16:9, dono único de superfície). */
@Composable
private fun EpisodeSmallPlayer(
    playerVm: PlayerViewModel,
    active: Boolean,
    onFullscreen: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black)
            .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
            .tvFocusClickable(focusedScale = 1.03f) { onFullscreen() },
    ) {
        com.streamplayer.app.feature.player.PlayerSurface(
            controller = playerVm.controller,
            modifier = Modifier.fillMaxSize(),
            useController = false,
            active = active,
        )
        Text(
            "✕ Parar",
            color = Color.White,
            fontSize = 11.sp,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .tvFocusClickable { playerVm.stopAndClear() }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Text(
            "Tocando — toque pra tela cheia",
            color = Color.White,
            fontSize = 11.sp,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
