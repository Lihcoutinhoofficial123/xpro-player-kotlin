package com.streamplayer.app.designsystem

import android.content.Context
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.streamplayer.core.CoverSizing
import java.util.Collections

/**
 * Pré-busca de capas (v2.3): enfileira as capas das fileiras/grades no
 * ImageLoader único do app ANTES de elas entrarem na tela, no MESMO tamanho
 * (bucket) que o [PosterCard] vai pedir — quando o cartão compõe, a capa já
 * está no cache de memória (hit direto, sem rede e sem decodificar de novo)
 * ou, no mínimo, no cache de disco.
 *
 * v2.9: quem chama passa a largura REAL do cartão calculada no painel
 * ([CoverSizing.gridCardImageWidthPx] / [CoverSizing.rowCardImageWidthPx],
 * a mesma conta do PosterCard) e a pré-busca acompanha a rolagem (próximas
 * fileiras). Antes as grades pré-buscavam 360px fixos → bucket 448 contra
 * 256/342 do cartão: nunca acertava o cache e expulsava as capas úteis.
 */
object CoverPrefetch {
    /** Teto de capas por chamada: pré-busca é aquecimento, não download do catálogo. */
    private const val MAX_BATCH = 60

    /** Teto da memória de deduplicação da sessão (chaves url+bucket). */
    private const val MAX_REMEMBERED = 1024

    /**
     * Capas já pré-buscadas nesta sessão (sucesso fica; erro sai pra poder
     * tentar de novo). Sem isso, rolar a grade pra cima e pra baixo
     * reenfileirava as mesmas capas a cada chamada.
     */
    private val remembered: MutableSet<String> =
        Collections.synchronizedSet(LinkedHashSet<String>())

    /**
     * Pré-busca [urls] (capas de filme/série) na largura [widthPx] — passe a
     * LARGURA REAL do cartão em pixels (dp × densidade da tela); o bucket
     * interno é o mesmo do [PosterCard], então o pedido do cartão acerta o
     * cache de memória. Deduplica (na chamada e na sessão) e limita o lote a
     * [MAX_BATCH] capas por chamada: chame de novo conforme a rolagem avança.
     */
    fun prefetch(
        context: Context,
        urls: List<String>,
        widthPx: Int,
    ) {
        if (urls.isEmpty()) return
        val appContext = context.applicationContext
        val bucket = coverBucketWidth(widthPx)
        val fresh =
            urls
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .map { url -> "$bucket|${tmdbPosterUrl(url, bucket)}" to url }
                .filter { (key, _) -> key !in remembered }
                .take(MAX_BATCH)
                .toList()
        if (fresh.isEmpty()) return
        synchronized(remembered) {
            fresh.forEach { (key, _) -> remembered.add(key) }
            // Poda os mais antigos: a deduplicação não pode crescer sem fim.
            while (remembered.size > MAX_REMEMBERED) {
                val eldest = remembered.iterator()
                if (!eldest.hasNext()) break
                eldest.next()
                eldest.remove()
            }
        }
        val loader = Coil.imageLoader(appContext)
        fresh.forEach { (key, url) ->
            loader.enqueue(
                buildCoverRequest(appContext, url, widthPx, crossfadeMs = 0) { success ->
                    // Falhou (rede/servidor): esquece a chave pra próxima
                    // chamada poder tentar de novo. Sucesso fica lembrado.
                    if (!success) remembered.remove(key)
                },
            )
        }
    }
}

/**
 * Bucket da capa (escada pura em [CoverSizing], testada no :core): cartão e
 * pré-busca quantizam pela mesma função — pedido idêntico, hit de cache.
 */
internal fun coverBucketWidth(widthPx: Int): Int = CoverSizing.bucketWidth(widthPx)

/**
 * Pedido de capa ÚNICO (cartão e pré-busca montam por aqui, idênticos):
 * tamanho do bucket em 2:3, [Precision.EXACT] (bitmap exatamente do bucket —
 * mais capas cabem no cache de memória e nenhuma é decodificada gigante pra
 * depois encolher na tela), hardware bitmap ligado e caches ligados.
 */
internal fun buildCoverRequest(
    context: Context,
    url: String,
    widthPx: Int,
    crossfadeMs: Int,
    onDone: ((Boolean) -> Unit)? = null,
): ImageRequest {
    val bucket = coverBucketWidth(widthPx)
    return ImageRequest
        .Builder(context)
        .data(tmdbPosterUrl(url, bucket))
        .size(bucket, bucket * 3 / 2)
        .precision(Precision.EXACT)
        .scale(Scale.FILL)
        .allowHardware(true)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(CachePolicy.ENABLED)
        .crossfade(crossfadeMs)
        .apply {
            if (onDone != null) {
                listener(
                    onError = { _, _ -> onDone(false) },
                    onSuccess = { _, _ -> onDone(true) },
                )
            }
        }.build()
}

/** Capa do TMDB no tamanho do bucket (lógica pura em [CoverSizing]). */
internal fun tmdbPosterUrl(
    url: String,
    widthPx: Int,
): String = CoverSizing.tmdbPosterUrl(url, widthPx)

/** Backdrop do TMDB com teto w1280 (lógica pura em [CoverSizing]). */
internal fun tmdbBackdropUrl(
    url: String,
    widthPx: Int,
): String = CoverSizing.tmdbBackdropUrl(url, widthPx)
