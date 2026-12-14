package com.streamplayer.app.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.AppHeader
import com.streamplayer.app.designsystem.BrandMark
import com.streamplayer.app.designsystem.CoverPrefetch
import com.streamplayer.app.designsystem.PosterCard
import com.streamplayer.app.designsystem.SectionNav
import com.streamplayer.app.designsystem.V41Button
import com.streamplayer.app.designsystem.tmdbBackdropUrl
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.feature.sports.SportsViewModel
import com.streamplayer.app.ui.AdultPinDialog
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.HomeDerivedRows
import com.streamplayer.app.ui.HomeHeroItem
import com.streamplayer.app.ui.HomeRowItem
import com.streamplayer.app.ui.HorizontalToggleButton
import com.streamplayer.app.ui.NowPlaying
import com.streamplayer.app.ui.PlayerViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.app.ui.TmdbUi
import com.streamplayer.app.ui.guard
import com.streamplayer.app.ui.matchTmdbTop10
import com.streamplayer.app.ui.paraVoceRow
import com.streamplayer.app.ui.recentesRow
import com.streamplayer.app.ui.rememberAdultGate
import com.streamplayer.app.ui.rememberTvLayout
import com.streamplayer.core.TitleCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * INÍCIO NO MOLDE DO APP ATUAL (v41) — fidelidade da v2.1, nesta ordem:
 * cabeçalho global → banner da marca → navegação principal → Gravações/
 * Downloads → herói → fileiras: Top 10 da semana, Continuar assistindo,
 * Jogos de hoje, Para você, Em alta, Filmes, Séries, Canais ao vivo,
 * Recém-adicionados. Cartões de 104px com o título ABAIXO da capa; sem
 * sinopse na Home; marca d'água da logo ao fundo.
 */
@Composable
fun HomeScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    playerVm: PlayerViewModel,
    sportsVm: SportsViewModel,
) {
    // Sessão com distinct: mudança de tema/acento não recompõe a Home inteira.
    val session by remember(appVm) {
        appVm.uiState.map { it.session }.distinctUntilChanged()
    }.collectAsState(initial = appVm.uiState.value.session)
    val currentSession = session ?: return
    val context = LocalContext.current
    // TV/paisagem é o desenho principal; retrato estreito é adaptação.
    val tv = rememberTvLayout()
    val wide = tv.wide
    val posterW = tv.posterWidthDp.dp
    // Largura real da capa da fileira (dp × densidade): cartão e pré-busca
    // pedem o mesmo bucket (v2.9; antes dp × 3 desencontrava).
    val posterCoverPx =
        com.streamplayer.core.CoverSizing
            .rowCardImageWidthPx(tv.posterWidthDp, LocalDensity.current.density)
    val scope = rememberCoroutineScope()
    val adultGate = rememberAdultGate()
    val xpro = remember { context.applicationContext as XProApp }

    val liveState by catalogVm.live.collectAsState()
    // Fileiras derivadas UMA vez no ViewModel (v2.2): nada de remapear o
    // catálogo inteiro em 5 derivações a cada emissão cache → rede.
    val rows by catalogVm.homeRows.collectAsState()

    LaunchedEffect(currentSession) {
        catalogVm.loadLive(currentSession)
        catalogVm.loadMovies(currentSession)
        catalogVm.loadSeries(currentSession)
    }

    // "Ao entrar, abrir o último canal" (Configurações → Interface): DEPOIS do
    // toque em Entrar (nunca auto-login) — sensação de TV a cabo.
    var openedLastChannel by remember { mutableStateOf(false) }
    LaunchedEffect(liveState.items) {
        if (openedLastChannel || liveState.items.isEmpty()) return@LaunchedEffect
        val settings = (context.applicationContext as XProApp).settings
        val open = settings.openLastChannel.firstOrNull() ?: false
        val lastId = settings.lastLiveChannelId.firstOrNull()
        if (open && lastId != null) {
            // Chave nova = conta|id original (vale na mescla); chave antiga
            // (id exibido) continua aceita.
            val channel =
                liveState.items.firstOrNull {
                    "${it.accountKey}|${it.sourceId}" == lastId || it.streamId.toString() == lastId
                }
            // Canal adulto NUNCA abre sozinho sem PIN.
            if (channel != null &&
                !com.streamplayer.core.StreamClassifier
                    .isAdultLabel(channel.name)
            ) {
                openedLastChannel = true
                playerVm.playResolving(
                    NowPlaying(
                        catalogVm.livePlayUrl(currentSession, channel),
                        TitleCleaner.clean(channel.name),
                        "live",
                        channel.streamId.toString(),
                        image = channel.streamIcon,
                        accountKey = channel.accountKey,
                        originalId = channel.sourceId.toString(),
                    ),
                ) { catalogVm.resolveLivePlayUrl(currentSession, channel) }
                appVm.navigateTo(Screen.Live)
            }
        }
    }

    val heroes = rows.heroes
    val top10 = rows.top10
    val paraVoce = rows.paraVoce
    val emAlta = rows.emAlta
    val recentes = rows.recentes
    val jogosDoDia = rows.jogosDoDia
    val showSports by remember { (context.applicationContext as XProApp).settings.showSportsOnHome }
        .collectAsState(initial = true)
    val resume by remember(currentSession) { catalogVm.resumeFlow(currentSession) }.collectAsState(initial = emptyList())
    val moviesState by catalogVm.movies.collectAsState()
    val seriesState by catalogVm.series.collectAsState()
    val favorites by remember(currentSession) { catalogVm.favoritesFlow(currentSession) }
        .collectAsState(initial = emptyList())
    val sportsState by sportsVm.state.collectAsState()

    // Jogos REAIS do dia (provedor esportivo), não só canais de esporte da lista.
    LaunchedEffect(currentSession, showSports) {
        // Só busca se ainda não tem os jogos de hoje (não refaz a rede à toa).
        if (showSports && sportsState.dayOffset == 0 && sportsState.matches.isEmpty() && !sportsState.loading) {
            sportsVm.load(currentSession)
        }
    }
    val jogosReais = sportsState.matches

    // Top 10 da semana: TMDB dá o RANKING, os itens vêm DA LISTA dele
    // (v2.6) — sem correspondência na lista, não entra; faltando pra
    // fechar 10, completa com os mais bem avaliados da própria lista.
    var tmdbTop by remember { mutableStateOf<List<TmdbUi.TopItem>>(emptyList()) }
    LaunchedEffect(Unit) { tmdbTop = TmdbUi.top10() }
    // Fora da main thread (v2.5): casar o Top 10 com o catálogo inteiro
    // dentro de remember travava a Home na abertura com catálogo grande
    // (relatório do aparelho). Um ÚNICO cálculo sequencial em
    // Dispatchers.Default (não três em paralelo disputando CPU com a
    // main em aparelho fraco): produceState mantém as fileiras
    // anteriores enquanto recalcula e cancela o cálculo velho a cada
    // emissão nova (cache -> rede).
    val derived by produceState(
        initialValue = HomeDerivedRows(top10 = top10, paraVoce = paraVoce, recentes = recentes),
        tmdbTop,
        favorites,
        resume,
        moviesState.items,
        seriesState.items,
        top10,
        paraVoce,
        recentes,
    ) {
        value =
            withContext(Dispatchers.Default) {
                val tmdbRows = matchTmdbTop10(tmdbTop, moviesState.items, seriesState.items)
                val matchedKeys = tmdbRows.map { "${it.kind}:${it.id}" }.toSet()
                val top10FromList =
                    (tmdbRows + top10.filter { "${it.kind}:${it.id}" !in matchedKeys }).take(10)
                HomeDerivedRows(
                    top10 = top10FromList,
                    paraVoce = paraVoceRow(favorites, resume, moviesState.items, seriesState.items, paraVoce),
                    recentes = recentesRow(moviesState.items, seriesState.items, recentes),
                )
            }
    }
    val top10Final = derived.top10
    val paraVoceFinal = derived.paraVoce
    val recentesFinal = derived.recentes

    // Pré-busca das capas das fileiras seguintes: quando a pessoa rola,
    // a capa já está no cache (frente de capas: CoverPrefetch).
    LaunchedEffect(rows, top10Final, paraVoceFinal, recentesFinal, posterCoverPx) {
        val urls =
            (top10Final + paraVoceFinal + emAlta + rows.filmes + rows.series + recentesFinal)
                .mapNotNull { it.image }
                .distinct()
        if (urls.isNotEmpty()) CoverPrefetch.prefetch(context, urls, posterCoverPx)
    }

    fun openItem(item: HomeRowItem) {
        when {
            item.id.isEmpty() && item.kind == "movie" -> appVm.navigateToTab(Screen.Movies)
            item.id.isEmpty() -> appVm.navigateToTab(Screen.Series)
            item.kind == "movie" -> appVm.navigateTo(Screen.MovieDetail(item.id, item.title, item.image))
            else -> appVm.navigateTo(Screen.SeriesDetail(item.id, item.title, item.image))
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AdultPinDialog(adultGate)
        // Marca d'água da logo (como na Home do v41).
        Text(
            "X",
            color = Color.White.copy(alpha = 0.04f),
            fontSize = 340.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.align(Alignment.Center),
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "cabecalho") {
                AppHeader(
                    onLista = {
                        playerVm.stopAndClear()
                        appVm.logout()
                    },
                    onSettings = { appVm.navigateTo(Screen.Settings) },
                )
            }
            // Banner da marca (.home-top-banner)
            item(key = "banner-marca") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF5A0D13), Color(0xFF181824), Color(0xFF0D0D14)),
                            ),
                        ).border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BrandMark(28)
                }
            }
            // Navegação principal (.nf-topnav)
            item(key = "navegacao") {
                SectionNav(active = "home") { screen -> if (screen != Screen.Home) appVm.navigateToTab(screen) }
            }
            // Ações do topo: Gravações e Downloads
            item(key = "acoes-topo") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    V41Button("⏺ Gravações", modifier = Modifier.weight(1f)) { appVm.navigateTo(Screen.Recordings) }
                    V41Button("⬇ Downloads", modifier = Modifier.weight(1f)) { appVm.navigateTo(Screen.Downloads) }
                    V41Button("🔍 Busca", modifier = Modifier.weight(1f)) { appVm.navigateTo(Screen.Search) }
                    HorizontalToggleButton()
                }
            }
            // Herói (.nf-hero)
            item(key = "heroi") {
                HeroBanner(
                    heroes = heroes,
                    wide = wide,
                    onOpen = { hero ->
                        when (hero.kind) {
                            "movie" -> appVm.navigateTo(Screen.MovieDetail(hero.id, hero.title, hero.image))
                            else -> appVm.navigateTo(Screen.SeriesDetail(hero.id, hero.title, hero.image))
                        }
                    },
                    onMyList = { hero -> catalogVm.toggleFavorite(currentSession, hero.kind, hero.id, hero.title, hero.image, null) },
                    favoriteKeys =
                        favorites.map { "${it.accountKey}|${it.kind}|${it.itemId}" }.toSet(),
                )
            }
            // ---------- Fileiras (ordem do v41) ----------
            if (top10Final.isNotEmpty()) {
                item(key = "titulo-top10") { SectionTitle("🏆 Top 10 da semana", tv.sectionTitleSp) }
                item(key = "fileira-top10") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(top10Final.withIndex().toList(), key = { "${it.index}:${it.value.kind}:${it.value.id}:${it.value.title}" }) { (idx, item) ->
                            Top10Card(rank = idx + 1, item = item, width = posterW) { openItem(item) }
                        }
                    }
                }
            }
            if (resume.isNotEmpty()) {
                item(key = "titulo-continuar") { SectionTitle("▶ Continuar assistindo", tv.sectionTitleSp) }
                item(key = "fileira-continuar") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(resume, key = { "${it.accountKey}:${it.kind}:${it.itemId}" }) { item ->
                            PosterCard(
                                title = item.name,
                                image = item.image,
                                badge =
                                    if (item.durationMs > 0 && item.durationMs > item.positionMs) {
                                        "Faltam ${((item.durationMs - item.positionMs) / 60000).coerceAtLeast(1)} min"
                                    } else {
                                        null
                                    },
                                modifier = Modifier.width(posterW),
                                coverWidthPx = posterCoverPx,
                            ) {
                                // Continuar SEMPRE pela conta de origem do
                                // registro (segunda lista/Stalker/M3U), com
                                // a URL resolvida — nunca credencial da
                                // conta principal com id de outra lista.
                                com.streamplayer.app.feature.player.PlayerHolder
                                    .resetAutoNextGuard()
                                val displayedId =
                                    catalogVm.displayedIdFor(item.accountKey, item.kind, item.itemId)
                                val displayedSeriesId =
                                    item.seriesId?.let {
                                        catalogVm.displayedIdFor(item.accountKey, "series", it)
                                    }
                                playerVm.playResolving(
                                    NowPlaying(
                                        // Vazia de propósito: resolve com a
                                        // extensão real antes de tocar.
                                        url = "",
                                        title = item.name,
                                        kind = item.kind,
                                        itemId = displayedId,
                                        seriesId = displayedSeriesId,
                                        image = item.image,
                                        accountKey = item.accountKey,
                                        originalId = item.itemId,
                                    ),
                                    startPositionMs = item.positionMs,
                                    fullscreenContext = context,
                                ) {
                                    catalogVm.resolveResumePlayUrl(
                                        currentSession,
                                        item.accountKey,
                                        item.kind,
                                        item.itemId,
                                        item.seriesId,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (showSports && (jogosReais.isNotEmpty() || jogosDoDia.isNotEmpty())) {
                item(key = "titulo-jogos") { SectionTitle("⚽ Jogos de hoje", tv.sectionTitleSp) }
                item(key = "fileira-jogos") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (jogosReais.isNotEmpty()) {
                            // Jogos REAIS do provedor: toque abre a Central
                            // Esportiva já com o cruzamento jogo → canal.
                            items(jogosReais, key = { it.id }) { match ->
                                val hora =
                                    remember(match.kickoffMs) {
                                        java.text
                                            .SimpleDateFormat("HH:mm", java.util.Locale("pt", "BR"))
                                            .format(java.util.Date(match.kickoffMs))
                                    }
                                Column(
                                    Modifier
                                        .width(if (wide) 240.dp else 190.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .tvFocusClickable(shape = RoundedCornerShape(10.dp)) { appVm.navigateTo(Screen.Sports) }
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        match.league,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${match.homeTeam} x ${match.awayTeam}",
                                        color = Color.White,
                                        fontSize = if (wide) 16.sp else 14.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        when {
                                            match.homeScore != null && match.awayScore != null ->
                                                "Placar: ${match.homeScore} x ${match.awayScore}" +
                                                    if (match.status.isNotBlank()) " • ${match.status}" else ""
                                            else -> "Começa às $hora • toque pra assistir"
                                        },
                                        color = Color(0xFFD4D4D8),
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        } else {
                            items(jogosDoDia, key = { it.streamId }) { ch ->
                                LiveRowCard(title = ch.name, image = ch.streamIcon) {
                                    scope.launch {
                                        adultGate.guard(xpro, ch.name) {
                                            playerVm.playResolving(
                                                NowPlaying(
                                                    catalogVm.livePlayUrl(currentSession, ch),
                                                    ch.name,
                                                    "live",
                                                    ch.streamId.toString(),
                                                    image = ch.streamIcon,
                                                    accountKey = ch.accountKey,
                                                    originalId = ch.sourceId.toString(),
                                                ),
                                                fullscreenContext = context,
                                            ) { catalogVm.resolveLivePlayUrl(currentSession, ch) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (paraVoceFinal.isNotEmpty()) {
                item(key = "titulo-para-voce") { SectionTitle("Para você", tv.sectionTitleSp) }
                item(key = "fileira-para-voce") { PosterRow(paraVoceFinal, posterW) { openItem(it) } }
            }
            if (emAlta.isNotEmpty()) {
                item(key = "titulo-em-alta") { SectionTitle("Em alta", tv.sectionTitleSp) }
                item(key = "fileira-em-alta") { PosterRow(emAlta, posterW) { openItem(it) } }
            }
            if (rows.filmes.isNotEmpty()) {
                item(key = "titulo-filmes") { SectionTitle("Filmes", tv.sectionTitleSp) }
                item(key = "fileira-filmes") { PosterRow(rows.filmes, posterW) { openItem(it) } }
            }
            if (rows.series.isNotEmpty()) {
                item(key = "titulo-series") { SectionTitle("Séries", tv.sectionTitleSp) }
                item(key = "fileira-series") { PosterRow(rows.series, posterW) { openItem(it) } }
            }
            if (rows.canais.isNotEmpty()) {
                item(key = "titulo-canais") { SectionTitle("Canais ao vivo", tv.sectionTitleSp) }
                item(key = "fileira-canais") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(rows.canais, key = { it.streamId }) { ch ->
                            LiveRowCard(title = ch.name, image = ch.streamIcon) {
                                scope.launch {
                                    adultGate.guard(xpro, ch.name) {
                                        playerVm.playResolving(
                                            NowPlaying(
                                                catalogVm.livePlayUrl(currentSession, ch),
                                                ch.name,
                                                "live",
                                                ch.streamId.toString(),
                                                image = ch.streamIcon,
                                                accountKey = ch.accountKey,
                                                originalId = ch.sourceId.toString(),
                                            ),
                                            fullscreenContext = context,
                                        ) { catalogVm.resolveLivePlayUrl(currentSession, ch) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (recentesFinal.isNotEmpty()) {
                item(key = "titulo-recentes") { SectionTitle("🆕 Recém-adicionados", tv.sectionTitleSp) }
                item(key = "fileira-recentes") { PosterRow(recentesFinal, posterW) { openItem(it) } }
            }
        }
    }
}

@Composable
private fun PosterRow(
    items: List<HomeRowItem>,
    width: androidx.compose.ui.unit.Dp,
    onOpen: (HomeRowItem) -> Unit,
) {
    val context = LocalContext.current
    val coverPx =
        com.streamplayer.core.CoverSizing
            .rowCardImageWidthPx(width.value.toInt(), LocalDensity.current.density)
    // Pré-busca das próximas capas da fileira, na largura real do cartão.
    LaunchedEffect(items, coverPx) {
        val next = items.drop(5).mapNotNull { it.image }
        if (next.isNotEmpty()) CoverPrefetch.prefetch(context, next, coverPx)
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { "${it.kind}:${it.id}:${it.title}" }, contentType = { "poster" }) { item ->
            PosterCard(title = item.title, image = item.image, modifier = Modifier.width(width), coverWidthPx = coverPx) {
                onOpen(item)
            }
        }
    }
}

/** Título de fileira do v41: barrinha vermelha 4×15 + texto 15sp 900. */
@Composable
private fun SectionTitle(
    text: String,
    sizeSp: Int = 15,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(15.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, color = Color.White, fontSize = sizeSp.sp, fontWeight = FontWeight.Black)
    }
}

/** Cartão de canal ao vivo da Home (.nf-card-live): 150px, capa 16:9, título abaixo. */
@Composable
private fun LiveRowCard(
    title: String,
    image: String?,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val clean =
        remember(title) { TitleCleaner.clean(title) }
    Column(
        Modifier.width(150.dp).tvFocusClickable(focusedScale = 1.08f, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF111116)),
            contentAlignment = Alignment.Center,
        ) {
            if (!image.isNullOrEmpty()) {
                AsyncImage(
                    model =
                        remember(image) {
                            coil.request.ImageRequest
                                .Builder(context)
                                .data(image)
                                .size(300, 170)
                                .crossfade(0)
                                .build()
                        },
                    contentDescription = clean,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(6.dp),
                )
            } else {
                Text("📺", fontSize = 20.sp)
            }
        }
        Text(clean, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Top 10 do v41: número gigante branco com contorno sobre a base da capa. */
@Composable
private fun Top10Card(
    rank: Int,
    item: HomeRowItem,
    width: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val coverPx =
        com.streamplayer.core.CoverSizing
            .rowCardImageWidthPx(width.value.toInt(), LocalDensity.current.density)
    Box(Modifier.tvFocusClickable(onClick = onClick)) {
        PosterCard(title = item.title, image = item.image, modifier = Modifier.width(width), coverWidthPx = coverPx) { onClick() }
        Box(Modifier.align(Alignment.BottomStart).padding(start = 2.dp, bottom = 26.dp)) {
            Text(rank.toString(), color = Color.Black, fontSize = 45.sp, fontWeight = FontWeight.Black)
            Text(
                rank.toString(),
                color = Color.White,
                fontSize = 44.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.padding(start = 1.dp, top = 1.dp),
            )
        }
    }
}

/**
 * Herói do v41 (.nf-hero): raio 12px, fundo em gradiente escuro avermelhado
 * com a imagem a 55% + véu, conteúdo ancorado embaixo — selo (pill vermelha),
 * título 26sp 900, sinopse 12sp (até 3 linhas) e os botões ▶ Assistir
 * (BRANCO) e + Minha Lista. Sem destaques, mostra o herói padrão do app.
 */
@Composable
@Suppress("CyclomaticComplexMethod") // tela Compose: ramos são estados da UI
private fun HeroBanner(
    heroes: List<HomeHeroItem>,
    wide: Boolean,
    onOpen: (HomeHeroItem) -> Unit,
    onMyList: (HomeHeroItem) -> Unit,
    favoriteKeys: Set<String> = emptySet(),
) {
    var index by remember { mutableIntStateOf(0) }
    val heroContext = LocalContext.current
    // Pré-busca dos próximos heróis no MESMO pedido do banner (tamanho e
    // URL de backdrop normalizada): hit de verdade, não só aquecimento.
    LaunchedEffect(heroes, wide) {
        val heroWidthPx = if (wide) 1280 else 780
        val heroHeightPx = if (wide) 720 else 440
        val loader = coil.Coil.imageLoader(heroContext)
        heroes.drop(1).mapNotNull { it.image }.forEach { image ->
            loader.enqueue(
                coil.request.ImageRequest
                    .Builder(heroContext)
                    .data(tmdbBackdropUrl(image, heroWidthPx))
                    .size(heroWidthPx, heroHeightPx)
                    .build(),
            )
        }
    }
    LaunchedEffect(heroes) {
        while (heroes.size > 1) {
            delay(7000)
            index = (index + 1) % heroes.size
        }
    }
    val hero =
        heroes.getOrNull(if (heroes.isEmpty()) 0 else index % heroes.size)
            ?: HomeHeroItem("X Pro", null, "movie", "", "Nº 1 EM ALTA HOJE", "Filmes, séries e canais ao vivo em um só lugar.")
    val context = LocalContext.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(if (wide) 300.dp else 240.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF3A0A0E), Color(0xFF141414))))
            .tvFocusClickable(shape = RoundedCornerShape(12.dp), focusedScale = 1.03f, enabled = hero.id.isNotEmpty()) { onOpen(hero) },
    ) {
        if (!hero.image.isNullOrEmpty()) {
            AsyncImage(
                model =
                    remember(hero.image, wide) {
                        coil.request.ImageRequest
                            .Builder(context)
                            .data(
                                com.streamplayer.app.designsystem
                                    .tmdbBackdropUrl(hero.image, if (wide) 1280 else 780),
                            )
                            // Teto do backdrop: w1280 em TV 1080p, w780 em
                            // 720p/celular — nunca o 'original' de MBs.
                            .size(if (wide) 1280 else 780, if (wide) 720 else 440)
                            .crossfade(true)
                            .build()
                    },
                contentDescription = hero.title,
                contentScale = ContentScale.Crop,
                // Placeholder estável: sem piscar enquanto a capa chega.
                placeholder =
                    androidx.compose.ui.graphics.painter
                        .ColorPainter(Color(0xFF1A0A0D)),
                modifier = Modifier.fillMaxSize(),
                alpha = 0.55f,
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.05f), Color.Black.copy(alpha = 0.55f))),
            ),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(
                if (hero.id.isEmpty()) hero.subtitle else "Nº ${index % maxOf(heroes.size, 1) + 1} EM ALTA HOJE",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                hero.title,
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (hero.plot.isNotEmpty()) {
                Text(
                    hero.plot,
                    color = Color(0xFFD4D4D8),
                    fontSize = 12.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(0.85f),
                )
            } else if (hero.id.isEmpty()) {
                Text(
                    "Filmes, séries e canais ao vivo em um só lugar.",
                    color = Color(0xFFD4D4D8),
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                V41Button("▶ Assistir", white = true) { if (hero.id.isNotEmpty()) onOpen(hero) }
                val inMyList =
                    "${hero.accountKey}|${hero.kind}|${hero.originalId}" in favoriteKeys
                V41Button(if (inMyList) "✓ Minha Lista" else "+ Minha Lista") {
                    if (hero.id.isNotEmpty()) onMyList(hero)
                }
            }
        }
    }
}
