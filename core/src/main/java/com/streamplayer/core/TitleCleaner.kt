package com.streamplayer.core

/**
 * Limpeza de títulos vindos das listas: muitos painéis devolvem nomes com
 * separadores pendurados na frente ("- A Fera do Pântano", "• Estreia",
 * "-- Filme"), que apareciam no hero, nos detalhes e nas grades.
 *
 * Regra: remove TODOS os separadores do início (repetidos, com ou sem espaço)
 * e colapsa espaços internos múltiplos. O miolo do título NÃO é tocado:
 * "A - B" continua "A - B".
 */
object TitleCleaner {
    private val LEADING_SEPARATORS =
        setOf('-', '–', '—', '•', '·', '*', '|', '»', '›', '>', '~', '#')

    // Pré-compilada UMA vez: compilar Regex a cada chamada custava ~2µs por
    // título e, numa varredura de catálogo grande (dezenas de milhares de
    // títulos), virava segundos de thread principal — causa do travamento
    // da Home na abertura na v2.4 (relatório do aparelho, 2026-12-10).
    private val WHITESPACE = Regex("\\s+")

    fun clean(raw: String?): String {
        var s = (raw ?: "").trim()
        while (s.isNotEmpty() && s.first() in LEADING_SEPARATORS) {
            s = s.substring(1).trimStart()
        }
        return s.replace(WHITESPACE, " ")
    }
}
