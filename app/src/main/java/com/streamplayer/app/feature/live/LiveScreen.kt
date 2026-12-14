package com.streamplayer.app.feature.live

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
import androidx.compose.foundation.lazy.LazyColumn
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
import coil.request.ImageRequest
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.AppHeader
import com.streamplayer.app.designsystem.CategoryColumn
import com.streamplayer.app.designsystem.CategoryEntry
import com.streamplayer.app.designsystem.CoverPrefetch
import com.streamplayer.app.designsystem.SearchFieldV41
import com.streamplayer.app.designsystem.SectionNav
import com.streamplayer.app.designsystem.V41Button
import com.streamplayer.app.designsystem.XProBorder
import com.streamplayer.app.designsystem.XProTextDim
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.feature.player.PlayerSurface
import com.streamplayer.app.integrations.LiveStreamDto
import com.streamplayer.app.integrations.ShortEpgResponse
import com.streamplayer.app.ui.AdultPinDialog
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.HorizontalToggleButton
import com.streamplayer.app.ui.NowPlaying
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.app.ui.guard
import com.streamplayer.app.ui.rememberAdultGate
import com.streamplayer.app.ui.rememberTvLayout
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AO VIVO NO MOLDE DO APP ATUAL (v41) — TRÊS COLUNAS na TV/paisagem
 * (ordem do Willian, v2.3): categorias à esquerda (24%), canais no meio
 * (34%) e prévia com player pequeno 16:9 + EPG à direita (42%) — larguras
 * proporcionais que preenchem qualquer TV (1280×720, 1920×1080, 4K).
 * NUNCA player em cima com categorias embaixo na TV: empilhar é só no
 * celular em pé (retrato estreito), onde a prévia vai no topo.
 * Toque: 1º toque no canal = toca no PLAYER PEQUENO; tocar no player pequeno
 * (ou de novo no canal que está tocando) = TELA CHEIA.
 */
@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod") // tela Compose do Ao Vivo
fun LiveScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
) {
    val session =
        appVm.uiState
            .collectAsState()
            .value.session ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { (context.applicationContext as XProApp).settings }
    val state by catalogVm.live.collectAsState()
    val nowPlaying by playerVm.nowPlaying.collectAsState()
    // Critério TV: paisagem/TV = 3 colunas sempre (1280×720 na TV é
    // 640dp e caía no empilhado com o breakpoint antigo de 700dp).
    val wide = rememberTvLayout().wide
    val adultGate = rememberAdultGate()
    val xpro = remember { context.applicationContext as XProApp }
    // Favoritos REAIS (estrela acende de verdade) e ordem manual dos canais.
    val favorites by remember(session) { catalogVm.favoritesFlow(session) }
        .collectAsState(initial = emptyList())
    // Favorito guarda conta+id ORIGINAL; o canal exibido pode ter id
    // remapeado na mescla — a estrela compara pela origem, não pelo exibido.
    val favoriteLiveIds =
        favorites.filter { it.kind == "live" }.map { "${it.accountKey}|${it.itemId}" }.toSet()
    val channelOrder by settings.channelOrder.collectAsState(initial = emptyList())
    var epgItems by remember { mutableStateOf<List<ShortEpgResponse.ShortEpgItem>>(emptyList()) }
    val query by catalogVm.liveQuery.collectAsState()

    LaunchedEffect(session) { catalogVm.loadLive(session) }

    // Esta tela TEM o player pequeno: a tela cheia pode devolver o canal pra cá.
    androidx.compose.runtime.DisposableEffect(Unit) {
        com.streamplayer.app.feature.player.PlayerHolder.liveSurfacePresent = true
        onDispose {
            com.streamplayer.app.feature.player.PlayerHolder.liveSurfacePresent = false
            // Sair da aba para o som (v2.8) — mesmo padrão de filme/série.
            // Com a tela cheia aberta o canal continua visível lá.
            val np = playerVm.nowPlaying.value
            if (
                np != null &&
                np.kind == "live" &&
                !com.streamplayer.app.feature.player.PlayerHolder.fullscreenOpen
            ) {
                playerVm.stopAndClear()
            }
        }
    }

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
    val filtered by androidx.compose.runtime.produceState<List<LiveStreamDto>>(
        initialValue = emptyList(),
        state.items,
        state.selectedCategory,
        query,
        channelOrder,
    ) {
        if (query.isNotEmpty()) kotlinx.coroutines.delay(150)
        value =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val base =
                    com.streamplayer.core.CatalogFilter
                        .filter(state.items, state.selectedCategory, query, { it.categoryId }, { it.name })
                // Ordem manual ↑↓ persistida: quem foi ordenado vem na ordem
                // salva; o resto mantém a ordem do painel, depois.
                if (channelOrder.isEmpty()) {
                    base
                } else {
                    val rank = channelOrder.withIndex().associate { (i, id) -> id to i }
                    base.sortedBy { rank[it.streamId.toString()] ?: Int.MAX_VALUE }
                }
            }
    }

    // Zap ⏮⏭ da tela cheia: vizinho RELATIVO ao canal que toca agora, na
    // lista visível/ordenada; null na ponta (botão some). Limpa ao sair.
    LaunchedEffect(filtered, session) {
        val visible = filtered
        com.streamplayer.app.feature.player.PlayerHolder.channelNavigator = { direction ->
            val currentId =
                com.streamplayer.app.feature.player.PlayerHolder.nowPlaying
                    ?.takeIf { it.kind == "live" }
                    ?.itemId
            val idx = visible.indexOfFirst { it.streamId.toString() == currentId }
            val target = if (idx < 0) null else visible.getOrNull(idx + direction)
            // Zap não entra em canal adulto sem PIN: devolve null (sem destino).
            if (target == null ||
                com.streamplayer.core.StreamClassifier
                    .isAdultLabel(target.name)
            ) {
                null
            } else {
                NowPlaying(
                    url = catalogVm.livePlayUrl(session, target),
                    title = TitleCleaner.clean(target.name),
                    kind = "live",
                    itemId = target.streamId.toString(),
                    image = target.streamIcon,
                    accountKey = target.accountKey,
                    originalId = target.sourceId.toString(),
                )
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            com.streamplayer.app.feature.player.PlayerHolder.channelNavigator = null
        }
    }

    // Pré-busca dos logos dos próximos canais (58dp × densidade real).
    val logoCoverPx =
        com.streamplayer.core.CoverSizing
            .rowCardImageWidthPx(58, androidx.compose.ui.platform.LocalDensity.current.density)
    LaunchedEffect(filtered, logoCoverPx) {
        val next = filtered.drop(10).take(40).mapNotNull { it.streamIcon }
        if (next.isNotEmpty()) CoverPrefetch.prefetch(context, next, logoCoverPx)
    }

    /** Move o canal ↑/↓ na lista visível e persiste a ordem inteira. */
    fun moveChannel(
        channel: LiveStreamDto,
        delta: Int,
    ) {
        val ids = filtered.map { it.streamId.toString() }.toMutableList()
        val from = ids.indexOf(channel.streamId.toString())
        val to = from + delta
        if (from < 0 || to !in ids.indices) return
        ids.removeAt(from)
        ids.add(to, channel.streamId.toString())
        // Mantém atrás os ids já ordenados que não estão nesta categoria/busca.
        val merged = ids + channelOrder.filter { it !in ids }
        scope.launch { settings.setChannelOrder(merged) }
    }

    fun toggleLiveFavorite(channel: LiveStreamDto) {
        catalogVm.toggleFavorite(
            session,
            "live",
            channel.streamId.toString(),
            channel.name,
            channel.streamIcon,
            state.categories.firstOrNull { it.categoryId == channel.categoryId }?.categoryName,
        )
    }

    LaunchedEffect(nowPlaying?.itemId, state.items) {
        val np = nowPlaying
        if (np != null && np.kind == "live") {
            val channel = state.items.firstOrNull { it.streamId.toString() == np.itemId }
            if (channel != null) {
                // Guia do canal anterior não fica sob o canal novo.
                epgItems = emptyList()
                epgItems = runCatching { catalogVm.epgNowNext(session, channel) }.getOrDefault(emptyList())
            }
        } else {
            epgItems = emptyList()
        }
    }

    // Vizinhos do zap pré-resolvidos (Stalker/create_link): o ⏮⏭ da tela
    // cheia é síncrono e precisa da URL pronta no registro.
    LaunchedEffect(nowPlaying?.itemId, filtered) {
        val currentId = nowPlaying?.takeIf { it.kind == "live" }?.itemId ?: return@LaunchedEffect
        val idx = filtered.indexOfFirst { it.streamId.toString() == currentId }
        if (idx < 0) return@LaunchedEffect
        listOfNotNull(filtered.getOrNull(idx - 1), filtered.getOrNull(idx + 1)).forEach { neighbor ->
            if (catalogVm.livePlayUrl(session, neighbor).isEmpty()) {
                runCatching { catalogVm.resolveLivePlayUrl(session, neighbor) }
            }
        }
    }

    fun playChannel(channel: LiveStreamDto) {
        if (nowPlaying?.itemId == channel.streamId.toString() && nowPlaying?.kind == "live") {
            playerVm.enterFullscreen(context) // 2º toque = tela cheia
        } else {
            // 1º toque = player pequeno; Stalker resolve a URL antes
            // (create_link) em vez de tocar vazio.
            playerVm.playResolving(
                NowPlaying(
                    url = catalogVm.livePlayUrl(session, channel),
                    title = TitleCleaner.clean(channel.name),
                    kind = "live",
                    itemId = channel.streamId.toString(),
                    image = channel.streamIcon,
                    accountKey = channel.accountKey,
                    originalId = channel.sourceId.toString(),
                ),
            ) { catalogVm.resolveLivePlayUrl(session, channel) }
            scope.launch {
                settings.setLastLiveChannel("${channel.accountKey}|${channel.sourceId}")
            }
        }
    }

    fun onChannelTap(channel: LiveStreamDto) {
        // PIN barrando AO ABRIR: canal adulto só toca depois do PIN certo.
        scope.launch {
            adultGate.guard(xpro, channel.name) { playChannel(channel) }
        }
    }

    val playingChannel = state.items.firstOrNull { it.streamId.toString() == nowPlaying?.itemId }

    AdultPinDialog(adultGate)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppHeader(
            onLista = {
                playerVm.stopAndClear()
                appVm.logout()
            },
            onSettings = { appVm.navigateTo(Screen.Settings) },
        )
        SectionNav(active = "live") { screen -> if (screen != Screen.Live) appVm.navigateToTab(screen) }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchFieldV41(value = query, onChange = { catalogVm.liveQuery.value = it }, modifier = Modifier.weight(1f))
            HorizontalToggleButton(modifier = Modifier.padding(end = 8.dp))
        }

        // Escolher categoria adulta pede o PIN ANTES de abrir a lista dela.
        fun onCategorySelect(id: String?) {
            val catName = state.categories.firstOrNull { it.categoryId == id }?.categoryName
            scope.launch {
                adultGate.guard(xpro, catName) { catalogVm.selectLiveCategory(id) }
            }
        }

        if (wide) {
            // TV/paisagem: TRÊS COLUNAS como o v41 — categorias 24% |
            // canais 34% | prévia (player pequeno + EPG) 42%. Proporcional:
            // preenche 1280×720, 1920×1080 e 4K sem estourar nem encolher.
            Row(Modifier.fillMaxSize()) {
                CategoryColumn(
                    header = "Categorias",
                    entries = catEntries,
                    selectedId = state.selectedCategory,
                    onSelect = { onCategorySelect(it) },
                    modifier = Modifier.weight(0.24f).fillMaxHeight(),
                    totalCount = state.items.size,
                )
                Column(Modifier.weight(0.34f).fillMaxHeight()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Canais", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black)
                        Spacer(Modifier.width(6.dp))
                        Text(filtered.size.toString(), color = XProTextDim, fontSize = 12.sp)
                        Spacer(Modifier.weight(1f))
                        Text("↑↓ ordena • ☆ favorita", color = XProTextDim, fontSize = 11.sp)
                    }
                    ChannelList(
                        loading = state.loading,
                        error = state.error,
                        channels = filtered,
                        playingId = nowPlaying?.takeIf { it.kind == "live" }?.itemId,
                        favoriteIds = favoriteLiveIds,
                        modifier = Modifier.fillMaxSize(),
                        onTap = { onChannelTap(it) },
                        onToggleFavorite = { toggleLiveFavorite(it) },
                        onMove = { ch, delta -> moveChannel(ch, delta) },
                    )
                }
                PreviewPanel(
                    playerVm = playerVm,
                    channel = playingChannel,
                    epgItems = epgItems,
                    isFavorite = playingChannel?.let { "${it.accountKey}|${it.sourceId}" } in favoriteLiveIds,
                    onFullscreen = { playerVm.enterFullscreen(context) },
                    onFavorite = { playingChannel?.let { toggleLiveFavorite(it) } },
                    onShowChannels = null,
                    modifier = Modifier.weight(0.42f).fillMaxHeight(),
                )
            }
        } else {
            // Celular em pé (retrato estreito): prévia no topo e
            // categorias/canais em colunas logo abaixo — adaptação, não o
            // desenho principal.
            PreviewPanel(
                playerVm = playerVm,
                channel = playingChannel,
                epgItems = epgItems,
                isFavorite = playingChannel?.let { "${it.accountKey}|${it.sourceId}" } in favoriteLiveIds,
                onFullscreen = { playerVm.enterFullscreen(context) },
                onFavorite = { playingChannel?.let { toggleLiveFavorite(it) } },
                onShowChannels = null,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxSize()) {
                CategoryColumn(
                    header = "Categorias",
                    entries = catEntries,
                    selectedId = state.selectedCategory,
                    onSelect = { onCategorySelect(it) },
                    modifier = Modifier.weight(0.36f).fillMaxHeight(),
                    totalCount = state.items.size,
                )
                ChannelList(
                    loading = state.loading,
                    error = state.error,
                    channels = filtered,
                    playingId = nowPlaying?.takeIf { it.kind == "live" }?.itemId,
                    favoriteIds = favoriteLiveIds,
                    modifier = Modifier.weight(0.64f).fillMaxHeight(),
                    onTap = { onChannelTap(it) },
                    onToggleFavorite = { toggleLiveFavorite(it) },
                    onMove = { ch, delta -> moveChannel(ch, delta) },
                )
            }
        }
    }
}

/** Coluna de canais — itens .item-btn do v41 (fundo --cd, borda --bd, raio 7px). */
@Composable
private fun ChannelList(
    loading: Boolean,
    error: String?,
    channels: List<LiveStreamDto>,
    playingId: String?,
    favoriteIds: Set<String>,
    modifier: Modifier = Modifier,
    onTap: (LiveStreamDto) -> Unit,
    onToggleFavorite: (LiveStreamDto) -> Unit,
    onMove: (LiveStreamDto, Int) -> Unit,
) {
    when {
        loading && channels.isEmpty() ->
            Box(modifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        error != null && channels.isEmpty() ->
            Box(modifier, contentAlignment = Alignment.Center) {
                Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
        channels.isEmpty() ->
            Box(modifier, contentAlignment = Alignment.TopCenter) {
                Text(
                    "Escolha uma categoria à esquerda. Toque 1x para ver a prévia, 2x para tela cheia.",
                    color = XProTextDim,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(12.dp),
                )
            }
        else ->
            LazyColumn(
                modifier = modifier,
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(channels, key = { it.streamId }) { channel ->
                    ChannelRow(
                        channel = channel,
                        isPlaying = playingId == channel.streamId.toString(),
                        isFavorite = "${channel.accountKey}|${channel.sourceId}" in favoriteIds,
                        onToggleFavorite = { onToggleFavorite(channel) },
                        onMove = { delta -> onMove(channel, delta) },
                    ) { onTap(channel) }
                }
            }
    }
}

@Composable
private fun ChannelRow(
    channel: LiveStreamDto,
    isPlaying: Boolean,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onMove: (Int) -> Unit,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(if (isPlaying) Color(0xFF291218) else MaterialTheme.colorScheme.surfaceVariant)
            .border(
                1.dp,
                if (isPlaying) MaterialTheme.colorScheme.primary else XProBorder,
                RoundedCornerShape(7.dp),
            ).tvFocusClickable(shape = RoundedCornerShape(7.dp), focusedScale = 1.03f, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(58.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("📺", fontSize = 16.sp)
            if (!channel.streamIcon.isNullOrEmpty()) {
                val logoDensity = androidx.compose.ui.platform.LocalDensity.current.density
                coil.compose.AsyncImage(
                    model =
                        remember(channel.streamIcon, logoDensity) {
                            ImageRequest
                                .Builder(context)
                                .data(channel.streamIcon)
                                .size((58 * logoDensity).toInt(), (40 * logoDensity).toInt())
                                .crossfade(0)
                                .build()
                        },
                    contentDescription = channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            TitleCleaner.clean(channel.name),
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // Ordenar ↑↓ (persistido) e estrela de favorito de verdade —
        // botões próprios, alcançáveis pelo controle remoto.
        Text(
            "↑",
            color = XProTextDim,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.tvFocusClickable { onMove(-1) }.padding(horizontal = 5.dp, vertical = 6.dp),
        )
        Text(
            "↓",
            color = XProTextDim,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.tvFocusClickable { onMove(1) }.padding(horizontal = 5.dp, vertical = 6.dp),
        )
        Text(
            if (isFavorite) "⭐" else "☆",
            color = if (isFavorite) Color(0xFFFFC93C) else XProTextDim,
            fontSize = 18.sp,
            modifier = Modifier.tvFocusClickable { onToggleFavorite() }.padding(horizontal = 5.dp, vertical = 4.dp),
        )
    }
}

/**
 * Painel de PRÉVIA do v41 (.right-col, fundo --pn): player pequeno 16:9 com o
 * overlay "Pronto para reproduzir", selos, "Guia de Programação", descrição,
 * o guia do canal aberto (linhas .epg-guide-row com horário dourado e barra
 * de progresso no programa atual) e as ações do canal.
 */
@Composable
private fun PreviewPanel(
    playerVm: PlayerViewModel,
    channel: LiveStreamDto?,
    epgItems: List<ShortEpgResponse.ShortEpgItem>,
    isFavorite: Boolean,
    onFullscreen: () -> Unit,
    onFavorite: () -> Unit,
    onShowChannels: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val nowPlaying by playerVm.nowPlaying.collectAsState()
    val playerState by playerVm.state.collectAsState()
    val fullscreenOpen by com.streamplayer.app.feature.player.PlayerHolder.fullscreenOpenFlow
        .collectAsState()
    val np = nowPlaying?.takeIf { it.kind == "live" }
    val context = LocalContext.current
    var showCast by remember { mutableStateOf(false) }
    var clock by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clock = fmt.format(Date())
            delay(20_000)
        }
    }
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surface)
            .padding(8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black)
                .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
                .tvFocusClickable(focusedScale = 1.03f, enabled = np != null) { onFullscreen() },
        ) {
            if (np != null) {
                PlayerSurface(
                    controller = playerVm.controller,
                    modifier = Modifier.fillMaxSize(),
                    useController = false,
                    active = !fullscreenOpen,
                )
            } else {
                Column(
                    Modifier.align(Alignment.Center).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text("X PRO • @williannn0921", color = Color(0xFFFF1E29), fontSize = 10.sp, fontWeight = FontWeight.Black)
                    Text("Pronto para reproduzir", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("Toque em uma categoria e escolha o canal", color = XProTextDim, fontSize = 11.sp)
                }
            }
        }
        // Recuperação esgotada avisa no player pequeno também (v2.9), com
        // tentar de novo — antes o canal congelava sem explicação nenhuma.
        playerState.error?.let { err ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(err, color = Color(0xFFFF6B6B), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                V41Button("🔄 Tentar de novo", red = true) { playerVm.retry() }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (np != null) "AO VIVO" else "PRONTO",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Text(
                "@williannn0921",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF272736))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(clock, color = XProTextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (np != null) {
            Text(
                channel?.let { TitleCleaner.clean(it.name) } ?: np.title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text("Guia de Programação", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
        if (np == null) {
            Text(
                "Abra uma categoria à esquerda e selecione um canal para assistir sem travar.",
                color = Color(0xFFD4D4D8),
                fontSize = 12.sp,
            )
        } else {
            EpgGuide(items = epgItems)
        }
        PreviewActions(
            playerVm,
            np,
            playerState.isPlaying,
            isFavorite,
            onFullscreen,
            onFavorite,
            onShowChannels,
            onCast = { showCast = true },
        )
        // Enquanto transmite, a barra de controle do Cast aparece aqui.
        com.streamplayer.app.feature.player
            .CastControlBar()
    }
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
}

/** Ações do canal na prévia (ordem do v41): Play/Pause, Tela Cheia, Favoritar, Externo, Transmitir, Canais. */
@Composable
private fun PreviewActions(
    playerVm: PlayerViewModel,
    np: NowPlaying?,
    isPlaying: Boolean,
    isFavorite: Boolean,
    onFullscreen: () -> Unit,
    onFavorite: () -> Unit,
    onShowChannels: (() -> Unit)?,
    onCast: () -> Unit,
) {
    val context = LocalContext.current
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            V41Button(if (isPlaying) "⏸ Play/Pause" else "⏯ Play/Pause") {
                if (isPlaying) playerVm.pause() else playerVm.resume()
            }
        }
        item {
            V41Button("⛶ Tela Cheia", red = true) { if (np != null) onFullscreen() }
        }
        item {
            V41Button(if (isFavorite) "⭐ Favoritar" else "☆ Favoritar") { if (np != null) onFavorite() }
        }
        item {
            V41Button("📲 Externo") {
                if (np != null) {
                    com.streamplayer.app.feature.player.ExternalActions
                        .openExternal(context, np.url, np.title)
                }
            }
        }
        item {
            V41Button("📺 Transmitir") { onCast() }
        }
        if (onShowChannels != null) {
            item {
                V41Button("📋 Canais") { onShowChannels() }
            }
        }
    }
}

/** Guia do canal aberto: programa no ar + próximos, no estilo .epg-guide-row. */
@Composable
private fun EpgGuide(items: List<ShortEpgResponse.ShortEpgItem>) {
    if (items.isEmpty()) {
        Text("Sem guia disponível para este canal.", color = XProTextDim, fontSize = 12.sp)
        return
    }
    val nowMs = System.currentTimeMillis()
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.take(6).forEach { item ->
            val startMs = item.startTimestamp * 1000
            val stopMs = item.stopTimestamp * 1000
            val current = startMs <= nowMs && stopMs > nowMs
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (current) Color(0xFF2A1215) else Color(0xFF1C1C28))
                    .border(1.dp, if (current) MaterialTheme.colorScheme.primary else Color(0xFF2A2A3A), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${timeFmt.format(Date(startMs))}–${timeFmt.format(Date(stopMs))}",
                        color = Color(0xFFFBBF24),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        item.title ?: "",
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (current && stopMs > startMs) {
                    val frac = ((nowMs - startMs).toFloat() / (stopMs - startMs).toFloat()).coerceIn(0f, 1f)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF2A2A3A)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(frac)
                                .height(4.dp)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
    }
}
