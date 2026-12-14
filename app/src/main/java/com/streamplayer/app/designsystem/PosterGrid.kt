package com.streamplayer.app.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.streamplayer.core.CoverSizing
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Grade de capas que rola sem lagar (v2.9):
 * - A largura REAL do cartão é calculada UMA vez aqui no painel
 *   ([CoverSizing.gridCardImageWidthPx]) e passada ao cartão e à pré-busca:
 *   mesmo bucket, mesma URL do TMDB, hit de cache. Antes a pré-busca pedia
 *   360px fixos (bucket 448) contra 256/342 do cartão — nunca acertava.
 * - A pré-busca ACOMPANHA a rolagem (snapshotFlow do último item visível):
 *   próximas 3 fileiras sempre aquecidas, não só o começo da lista.
 * - beyondViewportPageCount=1 compõe uma página além da tela e o
 *   contentType ajuda o reaproveitamento dos cartões.
 */
@Composable
fun <T> PosterGrid(
    items: List<T>,
    columns: Int,
    key: (T) -> Any,
    coverUrl: (T) -> String?,
    modifier: Modifier = Modifier,
    gridPaddingDp: Int = 10,
    spacingDp: Int = 10,
    verticalSpacingDp: Int = spacingDp,
    adaptiveMinCardDp: Int? = null,
    itemContent: @Composable (item: T, coverWidthPx: Int) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val gridState = rememberLazyGridState()
    BoxWithConstraints(modifier) {
        val paneWidthDp = maxWidth.value.toInt().coerceAtLeast(1)
        val effectiveColumns =
            if (adaptiveMinCardDp != null) {
                CoverSizing.adaptiveGridColumns(paneWidthDp, adaptiveMinCardDp, gridPaddingDp, spacingDp)
            } else {
                columns.coerceAtLeast(1)
            }
        val coverWidthPx =
            CoverSizing.gridCardImageWidthPx(
                paneWidthDp = paneWidthDp,
                columns = effectiveColumns,
                density = density,
                gridPaddingDp = gridPaddingDp,
                spacingDp = spacingDp,
            )
        // Pré-busca das próximas fileiras conforme a rolagem avança.
        LaunchedEffect(gridState, items, coverWidthPx, effectiveColumns) {
            val lastVisibleFlow =
                snapshotFlow {
                    gridState
                        .layoutInfo
                        .visibleItemsInfo
                        .lastOrNull()
                        ?.index ?: -1
                }
            lastVisibleFlow
                .distinctUntilChanged()
                .collect { lastVisible ->
                    val next =
                        items
                            .drop((lastVisible + 1).coerceAtLeast(0))
                            .take(effectiveColumns * PREFETCH_ROWS)
                            .mapNotNull(coverUrl)
                    if (next.isNotEmpty()) CoverPrefetch.prefetch(context, next, coverWidthPx)
                }
        }
        LazyVerticalGrid(
            columns =
                if (adaptiveMinCardDp != null) {
                    GridCells.Adaptive(minSize = adaptiveMinCardDp.dp)
                } else {
                    GridCells.Fixed(effectiveColumns)
                },
            state = gridState,
            contentPadding = PaddingValues(gridPaddingDp.dp),
            horizontalArrangement = Arrangement.spacedBy(spacingDp.dp),
            verticalArrangement = Arrangement.spacedBy(verticalSpacingDp.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(items, key = key, contentType = { "poster" }) { item ->
                itemContent(item, coverWidthPx)
            }
        }
    }
}

private const val PREFETCH_ROWS: Int = 3
