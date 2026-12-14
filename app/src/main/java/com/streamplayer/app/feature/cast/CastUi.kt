package com.streamplayer.app.feature.cast

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.streamplayer.app.XProApp
import com.streamplayer.app.designsystem.PosterCard
import com.streamplayer.app.designsystem.PosterGrid
import com.streamplayer.app.designsystem.XProBorder
import com.streamplayer.app.designsystem.tvFocusClickable
import com.streamplayer.app.ui.AdultPinDialog
import com.streamplayer.app.ui.AppViewModel
import com.streamplayer.app.ui.CatalogViewModel
import com.streamplayer.app.ui.Screen
import com.streamplayer.app.ui.guard
import com.streamplayer.app.ui.rememberAdultGate
import com.streamplayer.core.CastNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ELENCO IGUAL AO APP ATUAL (v41 #castBox): painel "Elenco" dentro do painel
 * principal do detalhe, depois dos botões — fileira horizontal de atores com
 * bola colorida de inicial (foto do TMDB por cima quando houver) e nome
 * embaixo. Toque abre a página do ator. Sem elenco, o painel some.
 */
@Composable
fun CastPanel(
    cast: String?,
    onActorClick: (String) -> Unit,
) {
    val names = remember(cast) { CastNames.parse(cast) }
    if (names.isEmpty()) return
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Elenco", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            itemsIndexed(names, key = { index, name -> "$index-$name" }) { index, name ->
                Column(
                    Modifier
                        .width(64.dp)
                        .tvFocusClickable { onActorClick(name) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CastBall(name = name, index = index, sizeDp = 52)
                    Text(
                        name,
                        color = Color(0xFFD4D4D8),
                        fontSize = 10.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(64.dp),
                    )
                }
            }
        }
    }
}

/** Bola do ator (.cast-ball): gradiente radial da paleta do v41 + inicial/foto. */
@Composable
fun CastBall(
    name: String,
    index: Int,
    sizeDp: Int,
) {
    val context = LocalContext.current
    val photo by produceState<String?>(initialValue = null, name) {
        value = (context.applicationContext as XProApp).tmdb.personPhotoUrl(name)
    }
    val colors = CastNames.ballColors(index).map { Color(it) }
    Box(
        Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            // v2.3 — CRASH provado no aparelho ("ending radius must be > 0" ao
            // ENTRAR no detalhe de filme/série e ao sair da tela cheia): o raio
            // vinha de um estado onSizeChanged que começa IntSize.Zero, então a
            // primeira composição criava Brush.radialGradient com raio 0 e o
            // Compose derrubava o app antes de qualquer filme/série rodar.
            // Agora desenha na FASE DE DESENHO, com o tamanho real já medido e
            // raio mínimo garantido — sem estado, sem primeira composição inválida.
            // v41: radial-gradient(circle at 32% 28%, clara, média 55%, escura 85%)
            .drawBehind {
                val radius = (maxOf(size.width, size.height) * 0.85f).coerceAtLeast(1f)
                drawRect(
                    brush =
                        Brush.radialGradient(
                            colors = colors,
                            center = Offset(size.width * 0.32f, size.height * 0.28f),
                            radius = radius,
                        ),
                )
            }.border(2.dp, Color(0xFF3F3F46), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!photo.isNullOrEmpty()) {
            AsyncImage(
                model = photo,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                CastNames.initial(name),
                color = Color.White,
                fontSize = (sizeDp * 0.38f).sp,
                fontWeight = FontWeight.Black,
            )
        }
    }
}

private data class ActorTitle(
    val kind: String,
    val id: String,
    val name: String,
    val image: String?,
    val category: String,
)

/**
 * PÁGINA DO ATOR (v41 #castView): ← Voltar, painel com avatar 72px + nome +
 * "N título(s) na sua lista" e a grade de capas da filmografia encontrada no
 * catálogo local (mesma busca do v41: elenco da lista de filmes e séries).
 */
@Composable
fun CastActorScreen(
    appVm: AppViewModel,
    catalogVm: CatalogViewModel,
    screen: Screen.CastActor,
) {
    val moviesState by catalogVm.movies.collectAsState()
    val seriesState by catalogVm.series.collectAsState()
    val adultGate = rememberAdultGate()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val xpro =
        androidx.compose.runtime.remember {
            context.applicationContext as com.streamplayer.app.XProApp
        }
    val titles by produceState<List<ActorTitle>>(
        initialValue = emptyList(),
        screen.name,
        moviesState.items,
        seriesState.items,
    ) {
        value =
            withContext(Dispatchers.Default) {
                val movieCats = moviesState.categories.associate { it.categoryId to it.categoryName }
                val seriesCats = seriesState.categories.associate { it.categoryId to it.categoryName }
                val fromMovies =
                    moviesState.items
                        .filter { CastNames.hasActor(it.cast, screen.name) }
                        .map {
                            ActorTitle(
                                "movie",
                                it.streamId.toString(),
                                it.name,
                                it.streamIcon,
                                movieCats[it.categoryId] ?: "",
                            )
                        }
                val fromSeries =
                    seriesState.items
                        .filter { CastNames.hasActor(it.cast, screen.name) }
                        .map {
                            ActorTitle(
                                "series",
                                it.seriesId.toString(),
                                it.name,
                                it.cover,
                                seriesCats[it.categoryId] ?: "",
                            )
                        }
                fromMovies + fromSeries
            }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, XProBorder, RoundedCornerShape(8.dp))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CastBall(name = screen.name, index = 0, sizeDp = 72)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(screen.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
                Text(
                    when {
                        (moviesState.loading || seriesState.loading) && titles.isEmpty() ->
                            "Procurando na sua lista…"
                        titles.size == 1 -> "1 título na sua lista"
                        else -> "${titles.size} títulos na sua lista"
                    },
                    color = Color(0xFFD4D4D8),
                    fontSize = 12.sp,
                )
            }
        }
        AdultPinDialog(adultGate)
        Spacer(Modifier.height(2.dp))
        PosterGrid(
            items = titles,
            columns = 3,
            key = { "${it.kind}:${it.id}" },
            coverUrl = { it.image },
            modifier = Modifier.fillMaxSize(),
            gridPaddingDp = 2,
            spacingDp = 8,
        ) { title, coverWidthPx ->
            PosterCard(
                title = title.name,
                image = title.image,
                subtitle = title.category.ifEmpty { null },
                framed = true,
                coverWidthPx = coverWidthPx,
            ) {
                scope.launch {
                    adultGate.guard(xpro, title.category.ifEmpty { title.name }) {
                        if (title.kind == "series") {
                            appVm.navigateTo(Screen.SeriesDetail(title.id, title.name, title.image))
                        } else {
                            appVm.navigateTo(Screen.MovieDetail(title.id, title.name, title.image))
                        }
                    }
                }
            }
        }
    }
}
