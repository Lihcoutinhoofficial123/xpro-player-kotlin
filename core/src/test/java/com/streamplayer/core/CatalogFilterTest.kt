package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Contagem/filtro de grade numa passada (desempenho da v2.2). */
class CatalogFilterTest {
    private data class Item(
        val name: String,
        val cat: String?,
    )

    private val items =
        listOf(
            Item("Filme A", "1"),
            Item("Filme B", "1"),
            Item("Filme C", "2"),
            Item("Sem categoria", null),
        )

    @Test
    fun `contagem por categoria`() {
        val counts = CatalogFilter.categoryCounts(items) { it.cat }
        assertEquals(2, counts["1"])
        assertEquals(1, counts["2"])
        assertEquals(1, counts[null])
    }

    @Test
    fun `filtro por categoria e busca`() {
        assertEquals(2, CatalogFilter.filter(items, "1", "", { it.cat }, { it.name }).size)
        assertEquals(4, CatalogFilter.filter(items, null, "", { it.cat }, { it.name }).size)
        assertEquals(
            listOf("Filme B"),
            CatalogFilter.filter(items, null, "filme b", { it.cat }, { it.name }).map { it.name },
        )
        assertEquals(0, CatalogFilter.filter(items, "2", "filme a", { it.cat }, { it.name }).size)
    }
}
