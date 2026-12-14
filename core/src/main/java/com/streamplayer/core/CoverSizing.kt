@file:Suppress("MagicNumber") // buckets, escada do TMDB e breakpoints SÃO a especificação

package com.streamplayer.core

import kotlin.math.roundToInt

/**
 * Tamanhos de capa (v2.9) — lógica PURA compartilhada entre o cartão e a
 * pré-busca, testável sem Android.
 *
 * DEFEITO da v2.8 (lagadas ao rolar): a pré-busca das grades pedia largura
 * fixa 360px → bucket 448, enquanto o cartão real media bucket 256/342.
 * A chave do cache de memória do Coil inclui o tamanho: a pré-busca NUNCA
 * acertava, baixava 60 capas grandes à toa (expulsando as úteis do cache)
 * e o cartão baixava tudo de novo ao rolar. Até a URL do TMDB divergia
 * (w500 da pré-busca × w342 do cartão) — nem o cache de disco acertava.
 *
 * Agora cartão e pré-busca calculam a largura pela MESMA função
 * ([gridCardImageWidthPx] / [rowCardImageWidthPx]) a partir da largura real
 * do painel, e o bucket sai da mesma escada: pedido idêntico = hit.
 */
object CoverSizing {
    /** Buckets de largura de capa (px): quantizar faz cartão e pré-busca pedirem o mesmo tamanho. */
    private val BUCKETS = intArrayOf(185, 256, 342, 448, 500, 640, 780)

    /** Menor bucket que cobre [widthPx] (nunca menor que o cartão: sem borrar). */
    fun bucketWidth(widthPx: Int): Int = BUCKETS.firstOrNull { it >= widthPx } ?: BUCKETS.last()

    /** Colunas da grade de capas conforme a largura disponível (fluido, sem estourar). */
    fun posterGridColumns(
        widthDp: Int,
        wide: Boolean,
    ): Int =
        when {
            !wide -> 3
            widthDp >= 1400 -> 8
            widthDp >= 1000 -> 6
            widthDp >= 760 -> 5
            else -> 4
        }

    /**
     * Largura REAL da imagem do cartão numa grade de colunas fixas: painel
     * menos padding lateral da grade, espaçamentos entre colunas e o
     * padding interno do cartão emoldurado (5dp de cada lado), em px.
     * É a largura que o cartão pede E a que a pré-busca usa — mesma conta,
     * mesmo bucket, em qualquer resolução/densidade.
     */
    fun gridCardImageWidthPx(
        paneWidthDp: Int,
        columns: Int,
        density: Float,
        gridPaddingDp: Int = 10,
        spacingDp: Int = 10,
        framed: Boolean = true,
    ): Int {
        val cols = columns.coerceAtLeast(1)
        val cardDp = (paneWidthDp - gridPaddingDp * 2 - spacingDp * (cols - 1)).toFloat() / cols
        val imageDp = if (framed) cardDp - FRAMED_PADDING_DP * 2 else cardDp
        return (imageDp * density).roundToInt().coerceAtLeast(1)
    }

    /** Largura da imagem numa fileira de cartões de largura fixa (dp → px). */
    fun rowCardImageWidthPx(
        cardWidthDp: Int,
        density: Float,
        framed: Boolean = false,
    ): Int {
        val imageDp = if (framed) cardWidthDp - FRAMED_PADDING_DP * 2 else cardWidthDp
        return (imageDp * density).roundToInt().coerceAtLeast(1)
    }

    /** Colunas que uma grade adaptativa (minSize) forma no painel — pra calcular o cartão. */
    fun adaptiveGridColumns(
        paneWidthDp: Int,
        minCardDp: Int,
        gridPaddingDp: Int,
        spacingDp: Int,
    ): Int {
        val usable = paneWidthDp - gridPaddingDp * 2
        return ((usable + spacingDp) / (minCardDp + spacingDp)).coerceAtLeast(1)
    }

    private const val FRAMED_PADDING_DP: Int = 5

    /** URL do CDN de imagens do TMDB com o token de tamanho capturado. */
    private val TMDB_IMAGE_URL = Regex("""^https?://image\.tmdb\.org/t/p/(original|w\d+|h\d+)(/.*)$""")

    /** Escada oficial de tamanhos de PÔSTER do TMDB (w92…w780 + original). */
    private val TMDB_POSTER_SIZES = intArrayOf(185, 342, 500, 780)

    /** Escada oficial de tamanhos de BACKDROP do TMDB (w300/w780/w1280). */
    private val TMDB_BACKDROP_SIZES = intArrayOf(300, 780, 1280)

    /**
     * Normaliza capa do TMDB pro menor tamanho oficial que cobre [widthPx]:
     * capa que o servidor entrega em `original`/`w780`/`w500` pra um cartão
     * de 294px na TV vira `w342` — menos rede, decodificação mais rápida e
     * cache de disco que rende muito mais capas. SÓ rebaixa (nunca amplia) e
     * só mexe nos tokens de pôster: w185 pra baixo já é pequeno, e
     * w300/w1280/h632 são tokens de backdrop/perfil — intocados. Servidor
     * desconhecido passa verbatim. http do TMDB sobe pra https.
     */
    fun tmdbPosterUrl(
        url: String,
        widthPx: Int,
    ): String {
        val match = TMDB_IMAGE_URL.matchEntire(url.trim()) ?: return url
        val (token, path) = match.destructured
        val target = TMDB_POSTER_SIZES.firstOrNull { it >= widthPx } ?: return "https://image.tmdb.org/t/p/$token$path"
        val current = token.removePrefix("w").toIntOrNull()
        val downgrade = token == "original" || (current != null && current > target && current in TMDB_POSTER_SIZES)
        val size = if (downgrade) "w$target" else token
        return "https://image.tmdb.org/t/p/$size$path"
    }

    /**
     * Idem pra backdrop (fundo cinematográfico do login/perfis): rebaixa pra
     * escada oficial de backdrop cobrindo [widthPx], com teto em w1280.
     * Só rebaixa; outro host passa verbatim.
     */
    fun tmdbBackdropUrl(
        url: String,
        widthPx: Int,
    ): String {
        val match = TMDB_IMAGE_URL.matchEntire(url.trim()) ?: return url
        val (token, path) = match.destructured
        val target = TMDB_BACKDROP_SIZES.firstOrNull { it >= widthPx } ?: TMDB_BACKDROP_SIZES.last()
        val current = token.removePrefix("w").toIntOrNull()
        val downgrade = token == "original" || (current != null && current > target && current in TMDB_BACKDROP_SIZES)
        val size = if (downgrade) "w$target" else token
        return "https://image.tmdb.org/t/p/$size$path"
    }
}
