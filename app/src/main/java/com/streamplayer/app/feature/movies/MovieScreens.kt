package com.streamplayer.app.feature.movies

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
import androidx.compose.runtime.produceState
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
import com.streamplayer.app.feature.cast.CastPanel
import com.streamplayer.app.feature.player.PlayerHolder
import com.streamplayer.app.feature.player.PlayerSurface
import com.streamplayer.app.integrations.DownloadWorker
import com.streamplayer.app.integrations.VodStreamDto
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
import com.streamplayer.core.CatalogFilter
import com.streamplayer.core.CoverSizing
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val WIDE_BREAKPOINT_DP: Int = 1100
private const val LANDSCAPE_BREAKPOINT_DP: Int = 700
private const val SEARCH_DEBOUNCE_MS: Long = 150

/**
 * FILMES NO MOLDE DO APP ATUAL (v41 .split.vod-side) — sem desvio:
 * categorias SEMPRE na coluna lateral (o desenho antigo de esconder ao
 * escolher foi removido no v41 e não volta), grade .poster-card ao lado.
 * Retrato: coluna 31% + 2 colunas de capas. Paisagem: coluna 30% + 4
 * colunas. Tela larga (≥1100): coluna 24% + 4 colunas, gap 14.
 * Subtítulo do cartão = nome da categoria (como no v41).
 * Filme abre DIRETO em tela cheia (regra do Willian).
 */
@Suppress("CyclomaticComplexMethod") // casca de layout celular × TV × retrato
@Composable
fun MoviesScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
) {
    val session =
        appVm.uiState
            .collectAsState()
            .value.session ?: return
    val state by catalogVm.movies.collectAsState()
    val query by catalogVm.moviesQuery.collectAsState()

    LaunchedEffect(session) { catalogVm.loadMovies(session) }

    // Contagem e filtro fora da main thread, numa passada (v2.2).
    val catEntries by produceState<List<CategoryEntry>>(
        initialValue = emptyList(),
        state.categories,
        state.items,
    ) {
        value =
            withContext(Dispatchers.Default) {
                val counts = CatalogFilter.categoryCounts(state.items) { it.categoryId }
                listOf(CategoryEntry(null, "Todas", state.items.size)) +
                    state.categories.map { cat ->
                        CategoryEntry(cat.categoryId, cat.categoryName, counts[cat.categoryId] ?: 0)
                    }
            }
    }
    val filtered by produceState<List<VodStreamDto>>(
        initialValue = emptyList(),
        state.items,
        state.selectedCategory,
        query,
    ) {
        if (query.isNotEmpty()) delay(SEARCH_DEBOUNCE_MS)
        value =
            withContext(Dispatchers.Default) {
                CatalogFilter.filter(state.items, state.selectedCategory, query, { it.categoryId }, { it.name })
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
                catalogVm.selectMovieCategory(id)
                if (!isTv) categoriesHidden = true
            }
        }
    }

    fun onOpenMovie(movie: VodStreamDto) {
        val catName = categoryNames[movie.categoryId]
        scope.launch {
            adultGate.guard(xpro, catName ?: movie.name) {
                appVm.navigateTo(Screen.MovieDetail(movie.streamId.toString(), movie.name, movie.streamIcon))
            }
        }
    }

    AdultPinDialog(adultGate)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = { appVm.logout() },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "movies") { screen -> if (screen != Screen.Movies) appVm.navigateToTab(screen) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SearchFieldV41(value = query, onChange = { catalogVm.moviesQuery.value = it }, modifier = Modifier.weight(1f))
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
            MoviePosterPane(
                columns = posterGridColumns(tv.widthDp, wide = tv.wide),
                catTitle = catTitle,
                loading = state.loading,
                error = state.error,
                items = filtered,
                categoryNames = categoryNames,
                onOpen = { onOpenMovie(it) },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (tv.wide) {
            // TV/paisagem: coluna de categorias LATERAL (24% — proporcional,
            // preenche qualquer TV) + grade fluida ao lado.
            Row(Modifier.fillMaxSize()) {
                CategoryColumn(
                    header = "Filmes",
                    entries = catEntries,
                    selectedId = state.selectedCategory,
                    onSelect = { onCategorySelect(it) },
                    modifier = Modifier.weight(0.24f).fillMaxHeight(),
                    totalCount = state.items.size,
                )
                MoviePosterPane(
                    columns = posterGridColumns(tv.widthDp, wide = true),
                    catTitle = catTitle,
                    loading = state.loading,
                    error = state.error,
                    items = filtered,
                    categoryNames = categoryNames,
                    onOpen = { onOpenMovie(it) },
                    modifier = Modifier.weight(0.76f).fillMaxHeight(),
                )
            }
        } else {
            // Retrato estreito (celular em pé): categorias em faixa no topo
            // e grade embaixo — adaptação, não o desenho principal.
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
            MoviePosterPane(
                columns = posterGridColumns(tv.widthDp, wide = false),
                catTitle = catTitle,
                loading = state.loading,
                error = state.error,
                items = filtered,
                categoryNames = categoryNames,
                onOpen = { onOpenMovie(it) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Painel da grade de filmes (título da categoria + estados + grade .poster-card). */
@Composable
private fun MoviePosterPane(
    columns: Int,
    catTitle: String,
    loading: Boolean,
    error: String?,
    items: List<VodStreamDto>,
    categoryNames: Map<String, String>,
    onOpen: (VodStreamDto) -> Unit,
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
                    key = { it.streamId },
                    coverUrl = { it.streamIcon },
                    modifier = Modifier.fillMaxSize(),
                ) { movie, coverWidthPx ->
                    PosterCard(
                        title = movie.name,
                        image = movie.streamIcon,
                        subtitle = categoryNames[movie.categoryId],
                        framed = true,
                        coverWidthPx = coverWidthPx,
                    ) {
                        onOpen(movie)
                    }
                }
        }
    }
}

/**
 * DETALHE DO FILME NO MOLDE DO V41 (.det-wrap): "← Voltar" no topo; painel
 * com capa 96×136 + selos/título/sinopse; botões na ordem do app atual
 * (▶ Assistir BRANCO, ▶ Continuar vermelho quando há progresso, ⏯
 * Play/Pause, ☆ Favoritar, ⬇ Baixar); painel ELENCO igual ao original;
 * player pequeno 16:9 ao voltar da tela cheia; relacionados da categoria.
 */
@Composable
fun MovieDetailScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
    screen: Screen.MovieDetail,
) {
    val session =
        appVm.uiState
            .collectAsState()
            .value.session ?: return
    val detail by catalogVm.vodDetail.collectAsState()
    val moviesState by catalogVm.movies.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCast by remember(screen.vodId) { mutableStateOf(false) }
    // Estrela vem do banco (outra tela desmarcar reflete aqui na hora) e
    // compara pela conta de origem + id original, não pelo id exibido.
    val favorites by remember(session) { catalogVm.favoritesFlow(session) }
        .collectAsState(initial = emptyList())
    val isFav =
        favorites.any {
            it.kind == "movie" &&
                catalogVm.displayedIdFor(it.accountKey, "movie", it.itemId) == screen.vodId
        }
    // Continuar atualiza ao voltar da tela cheia (posição nova/fim do filme).
    val resumeItems by remember(session) { catalogVm.resumeFlow(session) }
        .collectAsState(initial = emptyList())
    val resumeMs =
        resumeItems
            .firstOrNull {
                it.kind == "movie" &&
                    catalogVm.displayedIdFor(it.accountKey, "movie", it.itemId) == screen.vodId
            }?.positionMs ?: 0L

    LaunchedEffect(screen.vodId) {
        catalogVm.loadVodDetail(session, screen.vodId)
    }

    val info = detail?.info
    val playUrl = catalogVm.moviePlayUrl(session, screen.vodId, detail)
    val displayName = TitleCleaner.clean(info?.name ?: screen.name)

    // Nota + trailer do TMDB (busca pelo título limpo).
    var tmdb by remember(screen.vodId) { mutableStateOf<TmdbUi.Details?>(null) }
    LaunchedEffect(displayName) {
        if (displayName.isNotBlank()) tmdb = TmdbUi.details(displayName, isSeries = false)
    }

    // PLAYER PEQUENO DO DETALHE (identidade do app): o filme abre em tela cheia
    // e, ao voltar, SEGUE tocando aqui dentro. Sair do detalhe de vez para o vídeo.
    val nowPlaying by playerVm.nowPlaying.collectAsState()
    val playerState by playerVm.state.collectAsState()
    val fullscreenOpen by PlayerHolder.fullscreenOpenFlow.collectAsState()
    val playingHere = nowPlaying?.kind == "movie" && nowPlaying?.itemId == screen.vodId
    androidx.compose.runtime.DisposableEffect(screen.vodId) {
        onDispose {
            val np = playerVm.nowPlaying.value
            val mine = np != null && np.kind == "movie" && np.itemId == screen.vodId
            if (mine && !PlayerHolder.fullscreenOpen) {
                playerVm.stopAndClear()
            }
        }
    }

    val myCategoryId = moviesState.items.firstOrNull { it.streamId.toString() == screen.vodId }?.categoryId
    val related =
        remember(moviesState.items, myCategoryId) {
            if (myCategoryId == null) {
                emptyList()
            } else {
                moviesState.items.filter { it.categoryId == myCategoryId && it.streamId.toString() != screen.vodId }.take(12)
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
                    // Selos (.bdg): gênero, ano, duração, nota
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        info?.genre?.takeIf { it.isNotEmpty() }?.let { g -> item { DetailBadge(g) } }
                        info?.releasedate?.takeIf { it.isNotEmpty() }?.let { y -> item { DetailBadge(y.take(4)) } }
                        info?.duration?.takeIf { it.isNotEmpty() }?.let { d -> item { DetailBadge(d) } }
                        info?.rating?.takeIf { it.isNotEmpty() }?.let { r -> item { DetailBadge("★ $r") } }
                        tmdb?.rating?.let { r -> item { DetailBadge("TMDB ★ ${"%.1f".format(r)}") } }
                    }
                    Text(displayName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    info?.plot?.let {
                        Text(it, color = Color(0xFFD4D4D8), fontSize = 12.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            // Botões (.pacts) na ordem do app atual
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    V41Button("▶ Assistir", white = true) {
                        playerVm.playResolving(
                            NowPlaying(
                                if (detail == null) "" else playUrl,
                                displayName,
                                "movie",
                                screen.vodId,
                                image = screen.image,
                            ),
                            fullscreenContext = context,
                        ) { catalogVm.resolveMoviePlayUrl(session, screen.vodId, detail) }
                    }
                }
                if (resumeMs > 0) {
                    item {
                        V41Button("▶ Continuar", red = true) {
                            playerVm.playResolving(
                                NowPlaying(
                                    if (detail == null) "" else playUrl,
                                    displayName,
                                    "movie",
                                    screen.vodId,
                                    image = screen.image,
                                ),
                                startPositionMs = resumeMs,
                                fullscreenContext = context,
                            ) { catalogVm.resolveMoviePlayUrl(session, screen.vodId, detail) }
                        }
                    }
                }
                tmdb?.trailerYoutubeKey?.let { trailerKey ->
                    item {
                        V41Button("🎬 Trailer") { TmdbUi.openTrailer(context, trailerKey) }
                    }
                }
                if (playingHere) {
                    item {
                        V41Button(if (playerState.isPlaying) "⏸ Play/Pause" else "⏯ Play/Pause") {
                            if (playerState.isPlaying) playerVm.pause() else playerVm.resume()
                        }
                    }
                }
                item {
                    V41Button(if (isFav) "⭐ Favoritar" else "☆ Favoritar") {
                        catalogVm.toggleFavorite(
                            session,
                            "movie",
                            screen.vodId,
                            info?.name ?: screen.name,
                            screen.image,
                            moviesState.categories.firstOrNull { it.categoryId == myCategoryId }?.categoryName,
                        )
                    }
                }
                item {
                    V41Button("📲 Externo") {
                        scope.launch {
                            val url =
                                playUrl.ifEmpty {
                                    catalogVm.resolveMoviePlayUrl(session, screen.vodId, detail) ?: ""
                                }
                            if (url.isEmpty()) {
                                android.widget.Toast
                                    .makeText(context, "Não consegui abrir este filme nesta lista.", android.widget.Toast.LENGTH_SHORT)
                                    .show()
                            } else {
                                com.streamplayer.app.feature.player.ExternalActions
                                    .openExternal(context, url, displayName)
                            }
                        }
                    }
                }
                item {
                    V41Button("📺 Transmitir") { showCast = true }
                }
                item {
                    V41Button("⬇ Baixar") {
                        scope.launch {
                            val url =
                                playUrl.ifEmpty {
                                    catalogVm.resolveMoviePlayUrl(session, screen.vodId, detail) ?: ""
                                }
                            if (url.isEmpty()) {
                                android.widget.Toast
                                    .makeText(context, "Não consegui baixar este filme nesta lista.", android.widget.Toast.LENGTH_SHORT)
                                    .show()
                                return@launch
                            }
                            val db = (context.applicationContext as XProApp).db
                            // Chave estável: tocar de novo não duplica o download.
                            val key = "movie_${session.accountKey}_${screen.vodId}"
                            val existing = db.downloads().getByKey(key)
                            if (existing != null &&
                                existing.status != DownloadWorker.STATUS_FAILED &&
                                existing.status != DownloadWorker.STATUS_CANCELLED
                            ) {
                                android.widget.Toast
                                    .makeText(
                                        context,
                                        if (existing.status == DownloadWorker.STATUS_DONE) {
                                            "Este filme já está baixado (veja em Downloads)."
                                        } else {
                                            "Este filme já está baixando (veja em Downloads)."
                                        },
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                return@launch
                            }
                            val entity =
                                DownloadEntity(
                                    downloadKey = key,
                                    accountKey = session.accountKey,
                                    kind = "movie",
                                    itemId = screen.vodId,
                                    name = info?.name ?: screen.name,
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
                }
            }
            // Enquanto transmite, a barra de controle do Cast aparece aqui.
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
            CastPanel(cast = info?.cast) { actor ->
                appVm.navigateTo(Screen.CastActor(actor))
            }
            // Player pequeno do detalhe (#vboxVod, 16:9). Inativo enquanto a
            // tela cheia está aberta (dono único de superfície, v2.2).
            if (playingHere) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black)
                        .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
                        .tvFocusClickable(focusedScale = 1.03f) { playerVm.enterFullscreen(context) },
                ) {
                    PlayerSurface(
                        controller = playerVm.controller,
                        modifier = Modifier.fillMaxSize(),
                        useController = false,
                        active = !fullscreenOpen,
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
        }
        // Relacionados (#relBox) + pré-busca na largura real do cartão
        // (104dp × densidade — antes 312px fixos desencontravam o bucket).
        val relatedDensity = androidx.compose.ui.platform.LocalDensity.current.density
        val relatedCoverPx = CoverSizing.rowCardImageWidthPx(104, relatedDensity)
        LaunchedEffect(related, relatedCoverPx) {
            val urls = related.mapNotNull { it.streamIcon }
            if (urls.isNotEmpty()) CoverPrefetch.prefetch(context, urls, relatedCoverPx)
        }
        if (related.isNotEmpty()) {
            Text("Filmes relacionados", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(related, key = { it.streamId }) { movie ->
                    PosterCard(title = movie.name, image = movie.streamIcon, modifier = Modifier.width(104.dp), coverWidthPx = relatedCoverPx) {
                        appVm.navigateTo(Screen.MovieDetail(movie.streamId.toString(), movie.name, movie.streamIcon))
                    }
                }
            }
        }
    }
}

/** Selo .bdg do v41: fundo #272736, raio 4px, texto 10sp 800. */
@Composable
private fun DetailBadge(text: String) {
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
