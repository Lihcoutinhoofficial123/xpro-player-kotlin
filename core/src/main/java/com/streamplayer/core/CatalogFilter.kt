package com.streamplayer.core

/**
 * Contagem de categorias e filtro de grade em UMA passada (v2.2).
 *
 * Antes, cada tela contava `items.count {}` por categoria na thread
 * principal — O(categorias × itens) com catálogos de dezenas de milhares —
 * e a busca limpava o título de todos os itens a cada tecla, também na
 * main. Era parte do travamento percebido. Agora: contagem agrupada numa
 * passada só e filtro pensado pra rodar fora da main thread.
 */
object CatalogFilter {
    /** Quantos itens por categoria (null = sem categoria), numa passada. */
    fun <T> categoryCounts(
        items: List<T>,
        categoryIdOf: (T) -> String?,
    ): Map<String?, Int> = items.groupingBy(categoryIdOf).eachCount()

    /**
     * Filtra por categoria selecionada (null = todas) e busca textual sobre o
     * título limpo (mesma limpeza de prefixos do app atual).
     */
    fun <T> filter(
        items: List<T>,
        selectedCategory: String?,
        query: String,
        categoryIdOf: (T) -> String?,
        nameOf: (T) -> String,
    ): List<T> {
        val byCat =
            if (selectedCategory == null) {
                items
            } else {
                items.filter { categoryIdOf(it) == selectedCategory }
            }
        val q = query.trim().lowercase()
        if (q.isEmpty()) return byCat
        return byCat.filter { TitleCleaner.clean(nameOf(it)).lowercase().contains(q) }
    }
}
