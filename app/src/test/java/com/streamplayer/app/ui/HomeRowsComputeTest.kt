package com.streamplayer.app.ui

import com.streamplayer.app.integrations.SeriesItemDto
import com.streamplayer.app.integrations.VodStreamDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Derivações da Home (v2.5): casamento Top 10 TMDB × catálogo com
 * índice O(N) — antes era varredura 10 × catálogo na main thread e
 * travou a Home do aparelho com catálogo grande. Aqui: correção do
 * casamento e orçamento de tempo com 30 mil filmes + 12 mil séries.
 */
class HomeRowsComputeTest {
    private fun top(title: String) = TmdbUi.TopItem(title = title, posterUrl = "https://tmdb/$title.jpg", kind = "movie", rating = 8.0)

    @Test
    fun casaFilmePeloTituloLimpoEFilmeTemPrioridade() {
        val movies =
            listOf(
                VodStreamDto(name = "- Duna: Parte Dois", streamId = 11, streamIcon = "capa-filme"),
                VodStreamDto(name = "Duna: Parte Dois", streamId = 12, streamIcon = "capa-duplicada"),
            )
        val series =
            listOf(
                SeriesItemDto(name = "Duna: Parte Dois", seriesId = 21, cover = "capa-serie"),
            )
        val rows = matchTmdbTop10(listOf(top("Duna: Parte Dois")), movies, series)
        assertEquals(1, rows.size)
        // Primeiro da lista vence e filme tem prioridade sobre série.
        assertEquals("11", rows[0].id)
        assertEquals("movie", rows[0].kind)
        assertEquals("capa-filme", rows[0].image)
    }

    @Test
    fun semCasamentoNaoEntraNaFileira() {
        // Ordem do Willian (v2.6): TMDB é só ranking; item exibido vem
        // DA LISTA dele. Filme fora da lista (nem lançado) não aparece.
        val rows =
            matchTmdbTop10(
                listOf(top("Titulo Que Nao Esta Na Lista"), top("Outro Filme")),
                listOf(VodStreamDto(name = "Outro Filme", streamId = 1)),
                emptyList(),
            )
        assertEquals(1, rows.size)
        assertEquals("1", rows[0].id)
    }

    @Test
    fun catalogoGrandeDentroDoOrcamento() {
        val prefixes = listOf("Filme - ", "- ", "4K | ", "[LEG] ", "Dublado - ", "")
        val movies =
            (1..30_000).map { i ->
                VodStreamDto(
                    name = prefixes[i % prefixes.size] + "Titulo Do Filme Numero $i (${1990 + i % 36})",
                    streamId = 100_000L + i,
                    categoryId = "1",
                    rating = "7.${i % 10}",
                    added = (1_760_000_000L + i).toString(),
                )
            }
        val series =
            (1..12_000).map { i ->
                SeriesItemDto(
                    name = prefixes[i % prefixes.size] + "Serie Numero $i",
                    seriesId = 200_000L + i,
                    categoryId = "1",
                    rating = "8.${i % 10}",
                    releaseDate = "2024-01-01",
                )
            }
        val tops = (1..10).map { top("Titulo TMDB Sem Casamento $it") }

        val start = System.nanoTime()
        val topRows = matchTmdbTop10(tops, movies, series)
        val recentes = recentesRow(movies, series, emptyList())
        val elapsedMs = (System.nanoTime() - start) / 1_000_000

        assertEquals(0, topRows.size)
        assertTrue(recentes.isNotEmpty())
        println("HOME-COMPUTE catalogo grande: ${elapsedMs}ms")
        // A varredura antiga (10 × catálogo) passava de 1,6s numa CPU
        // rápida de bancada; o índice fica bem abaixo de 1s.
        assertTrue("derivações levaram ${elapsedMs}ms (limite 1000ms)", elapsedMs < 1_000)
    }
}
