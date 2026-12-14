package com.streamplayer.core

/**
 * Elenco igual ao app atual (v41): os nomes vêm do campo `cast` do painel
 * Xtream (texto separado por vírgulas), no máximo 12, e cada ator ganha uma
 * bola colorida com a inicial (foto do TMDB entra por cima quando houver).
 *
 * Espelho fiel do `parseCast` + `ACC_COLORS`/`accBallBg` do index.html.
 */
object CastNames {
    const val MAX_CAST: Int = 12

    /** Paleta das bolas do elenco (v41 ACC_COLORS): claro, base, escuro. */
    val BALL_COLORS: List<List<Long>> =
        listOf(
            listOf(0xFFFF6B73, 0xFFE50914, 0xFF7A060D),
            listOf(0xFF60A5FA, 0xFF2563EB, 0xFF1E3A8A),
            listOf(0xFF4ADE80, 0xFF16A34A, 0xFF14532D),
            listOf(0xFFC084FC, 0xFF9333EA, 0xFF581C87),
            listOf(0xFFFB923C, 0xFFEA580C, 0xFF7C2D12),
        )

    /** Cor da bola do ator na posição [index] (ciclo de 5, como no v41). */
    fun ballColors(index: Int): List<Long> = BALL_COLORS[((index % BALL_COLORS.size) + BALL_COLORS.size) % BALL_COLORS.size]

    /** Inicial mostrada na bola (primeira letra maiúscula; "A" se vazio). */
    fun initial(name: String): String =
        name
            .trim()
            .firstOrNull()
            ?.uppercaseChar()
            ?.toString() ?: "A"

    /**
     * `parseCast` do v41: texto separado por vírgulas → nomes limpos,
     * sem vazios, no máximo [MAX_CAST]. Null/vazio = sem elenco.
     */
    fun parse(cast: String?): List<String> {
        if (cast.isNullOrBlank()) return emptyList()
        return cast
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_CAST)
    }

    /** O título [titleCast] tem o ator [actor]? (comparação exata, sem caixa — castTitles do v41). */
    fun hasActor(
        titleCast: String?,
        actor: String,
    ): Boolean {
        val low = actor.trim().lowercase()
        if (low.isEmpty()) return false
        return parse(titleCast).any { it.lowercase() == low }
    }
}
