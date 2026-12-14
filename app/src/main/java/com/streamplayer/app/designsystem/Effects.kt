package com.streamplayer.app.designsystem

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.rememberLottieComposition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Palette (Refino 2): extrai a cor dominante de uma capa pra alimentar o
 * visual da tela de detalhe (gradiente/tom). Retorna null se falhar.
 */
suspend fun dominantColorOf(
    context: Context,
    imageUrl: String?,
): Color? {
    if (imageUrl.isNullOrBlank()) return null
    return withContext(Dispatchers.IO) {
        runCatching {
            // Loader ÚNICO do app (o da fábrica com os caches) — na v1 cada detalhe
            // criava um ImageLoader novo, sem compartilhar cache nenhum.
            val loader = coil.Coil.imageLoader(context)
            val request =
                ImageRequest
                    .Builder(context)
                    // v2.3: capa do TMDB em w185 (a menor que cobre os 96px da
                    // análise) — antes baixava o arquivo original inteiro só
                    // pra extrair uma cor. READ_ONLY: aproveita o cache se
                    // estiver lá, mas não guarda bitmap de 96px no cache de
                    // memória das capas de verdade.
                    .data(tmdbPosterUrl(imageUrl, 96))
                    .allowHardware(false)
                    .size(96, 96)
                    .precision(Precision.EXACT)
                    .memoryCachePolicy(CachePolicy.READ_ONLY)
                    .build()
            val result = loader.execute(request) as? SuccessResult ?: return@runCatching null
            val bitmap =
                (result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    ?: return@runCatching null
            val palette = Palette.from(bitmap as Bitmap).generate()
            val rgb = palette.getDominantColor(0)
            if (rgb == 0) null else Color(rgb)
        }.getOrNull()
    }
}

/**
 * Carregamento premium com Lottie (assets/loading.json — três pontos X Pro).
 * Se a animação falhar ao carregar, cai pro indicador padrão (nunca trava).
 */
@Composable
fun PremiumLoading(modifier: Modifier = Modifier) {
    val composition by rememberLottieComposition(LottieCompositionSpec.Asset("loading.json"))
    Box(modifier, contentAlignment = Alignment.Center) {
        if (composition != null) {
            LottieAnimation(
                composition = composition,
                iterations = LottieConstants.IterateForever,
                modifier = Modifier.size(120.dp),
            )
        } else {
            CircularProgressIndicator(color = Color(0xFFD5001C))
        }
    }
}
