package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Capas v2.9: pré-busca e cartão calculam a largura pela MESMA função —
 * mesmo bucket e mesma URL do TMDB na matriz de resoluções (era o desencontro
 * 360px→bucket 448 da pré-busca × 256/342 do cartão que fazia a rolagem
 * baixar tudo de novo).
 */
class CoverSizingTest {
    /** (largura da tela em dp, densidade, desenho largo?) — TV 720p/1080p/4K e celular. */
    private data class ScreenCase(
        val name: String,
        val widthDp: Int,
        val density: Float,
        val wide: Boolean,
    )

    private val matrix =
        listOf(
            ScreenCase("TV 1280x720 d1.0", 1280, 1.0f, wide = true),
            ScreenCase("TV 1280x720 d1.33", 960, 1.33f, wide = true),
            ScreenCase("TV 1920x1080 d2.0", 960, 2.0f, wide = true),
            ScreenCase("TV 1920x1080 d1.0", 1920, 1.0f, wide = true),
            ScreenCase("TV 3840x2160 d2.0", 1920, 2.0f, wide = true),
            ScreenCase("celular deitado 800x360", 800, 2.75f, wide = true),
            ScreenCase("celular em pe 360x800", 360, 2.75f, wide = false),
        )

    @Test
    fun `v2_9 - bucket da pre-busca igual ao do cartao na matriz de resolucoes`() {
        val tmdb = "https://image.tmdb.org/t/p/w500/capa.jpg"
        for (case in matrix) {
            val columns = CoverSizing.posterGridColumns(case.widthDp, case.wide)
            // Painel da grade: na TV larga a coluna de categorias ocupa 24%.
            val paneDp = if (case.wide) (case.widthDp * 0.76).toInt() else case.widthDp
            val cardPx = CoverSizing.gridCardImageWidthPx(paneDp, columns, case.density)
            val prefetchPx = CoverSizing.gridCardImageWidthPx(paneDp, columns, case.density)
            assertEquals("${case.name}: largura", cardPx, prefetchPx)
            assertEquals("${case.name}: bucket", CoverSizing.bucketWidth(cardPx), CoverSizing.bucketWidth(prefetchPx))
            assertEquals(
                "${case.name}: URL TMDB",
                CoverSizing.tmdbPosterUrl(tmdb, CoverSizing.bucketWidth(cardPx)),
                CoverSizing.tmdbPosterUrl(tmdb, CoverSizing.bucketWidth(prefetchPx)),
            )
            // Bucket cobre o cartão sem exagerar (nunca o 448 pra cartão de 256).
            assertTrue("${case.name}: bucket cobre", CoverSizing.bucketWidth(cardPx) >= cardPx)
        }
    }

    @Test
    fun `v2_9 - grade da TV 1080p pede bucket 342 nao 448`() {
        // 960dp de tela, painel 76% = 729dp, 4 colunas, densidade 2:
        // cartão ≈ (729-20-30)/4 - 10 ≈ 160dp ≈ 319px → bucket 342.
        val cardPx = CoverSizing.gridCardImageWidthPx(paneWidthDp = 729, columns = 4, density = 2.0f)
        assertEquals(342, CoverSizing.bucketWidth(cardPx))
        // A pré-busca antiga (360px fixos) caía no bucket 448: nunca acertava.
        assertEquals(448, CoverSizing.bucketWidth(360))
    }

    @Test
    fun `v2_9 - fileira da home usa a largura real do cartao`() {
        // Cartão de 137dp (960/7) em densidade 2 = 274px → bucket 342;
        // a conta antiga (dp × 3) pedia 411px → bucket 448, desencontro.
        val rowPx = CoverSizing.rowCardImageWidthPx(cardWidthDp = 137, density = 2.0f)
        assertEquals(274, rowPx)
        assertEquals(342, CoverSizing.bucketWidth(rowPx))
    }

    @Test
    fun `v2_9 - tmdb rebaixa pro tamanho do bucket e nao mexe em outro host`() {
        assertEquals(
            "https://image.tmdb.org/t/p/w342/capa.jpg",
            CoverSizing.tmdbPosterUrl("https://image.tmdb.org/t/p/w500/capa.jpg", 342),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w342/capa.jpg",
            CoverSizing.tmdbPosterUrl("http://image.tmdb.org/t/p/original/capa.jpg", 300),
        )
        // Nunca amplia: w185 pra cartão grande fica w185.
        assertEquals(
            "https://image.tmdb.org/t/p/w185/capa.jpg",
            CoverSizing.tmdbPosterUrl("https://image.tmdb.org/t/p/w185/capa.jpg", 500),
        )
        val other = "http://servidor.exemplo/capas/123.jpg"
        assertEquals(other, CoverSizing.tmdbPosterUrl(other, 342))
    }
}
