package com.streamplayer.core

import java.text.Normalizer

/**
 * Central esportiva — cruzamento jogo × canais que transmitem.
 *
 * A associação é feita SEM depender de API paga: cruza os dados do jogo
 * (times, competição, horário) com o EPG (XMLTV/guia do próprio servidor do
 * cliente): título/descrição dos programas no horário do jogo + nome do canal.
 * Cada associação recebe um grau de confirmação:
 *  - ALTA: os DOIS times aparecem no título/descrição do programa (ou no nome do canal).
 *  - MEDIA: UM dos times aparece.
 *  - BAIXA: só a competição ou um programa esportivo genérico no horário do jogo.
 */
data class SportsMatch(
    val id: String,
    val homeTeam: String,
    val awayTeam: String,
    val league: String,
    val kickoffMs: Long,
    val homeScore: Int? = null,
    val awayScore: Int? = null,
    val status: String = "",
    /** Id da liga no provedor (pra buscar a classificação); vazio se o provedor não der. */
    val leagueId: String = "",
)

data class EpgSlot(
    val channelId: String,
    val channelName: String,
    val title: String,
    val description: String,
    val startMs: Long,
    val stopMs: Long,
)

enum class MatchConfidence { ALTA, MEDIA, BAIXA }

data class ChannelMatch(
    val slot: EpgSlot,
    val confidence: MatchConfidence,
    val score: Int,
)

object SportsMatcher {
    /** Janela aceita: do pré-jogo (30 min antes) até 3h depois do apito inicial. */
    const val PRE_GAME_MS: Long = 30 * 60_000L
    const val POST_GAME_MS: Long = 3 * 3_600_000L

    private val GENERIC_LIVE_WORDS =
        listOf(
            "ao vivo",
            "live",
            "futebol",
            "football",
            "soccer",
            "jogo",
            "partida",
        )

    fun normalize(text: String): String {
        val noAccents =
            Normalizer
                .normalize(text, Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
        return noAccents.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    private fun significantTokens(text: String): Set<String> = normalize(text).split(' ').filter { it.length >= 3 }.toSet()

    /** O time está "presente" no texto se o nome completo aparece OU todos os tokens relevantes aparecem. */
    fun teamPresent(
        team: String,
        textNormalized: String,
        textTokens: Set<String>,
    ): Boolean {
        val teamNorm = normalize(team)
        if (teamNorm.isNotEmpty() && textNormalized.contains(teamNorm)) return true
        val tokens = significantTokens(team)
        return tokens.isNotEmpty() && textTokens.containsAll(tokens)
    }

    fun matchChannels(
        match: SportsMatch,
        slots: List<EpgSlot>,
    ): List<ChannelMatch> {
        val windowStart = match.kickoffMs - PRE_GAME_MS
        val windowStop = match.kickoffMs + POST_GAME_MS
        val leagueTokens = significantTokens(match.league)
        val out = ArrayList<ChannelMatch>()
        for (slot in slots) {
            if (slot.stopMs < windowStart || slot.startMs > windowStop) continue
            val text = "${slot.title} ${slot.description}"
            val textNorm = normalize(text)
            val textTokens = significantTokens(text)
            val channelNorm = normalize(slot.channelName)
            val channelTokens = significantTokens(slot.channelName)

            val homeInText = teamPresent(match.homeTeam, textNorm, textTokens)
            val awayInText = teamPresent(match.awayTeam, textNorm, textTokens)
            val homeInChannel = teamPresent(match.homeTeam, channelNorm, channelTokens)
            val awayInChannel = teamPresent(match.awayTeam, channelNorm, channelTokens)

            var score = 0
            if (homeInText && awayInText) {
                score += 100
            } else if (homeInText || awayInText) {
                score += 50
            }
            if (homeInChannel && awayInChannel) {
                score += 80
            } else if (homeInChannel || awayInChannel) {
                score += 35
            }
            if (leagueTokens.isNotEmpty() && textTokens.containsAll(leagueTokens)) score += 20
            if (score == 0 && leagueTokens.isNotEmpty() && textTokens.intersect(leagueTokens).isNotEmpty()) score += 10
            if (score == 0 && GENERIC_LIVE_WORDS.any { textNorm.contains(it) }) score += 20

            if (score >= 20) {
                val confidence =
                    when {
                        score >= 100 -> MatchConfidence.ALTA
                        score >= 50 -> MatchConfidence.MEDIA
                        else -> MatchConfidence.BAIXA
                    }
                out += ChannelMatch(slot, confidence, score)
            }
        }
        return out.sortedWith(compareByDescending<ChannelMatch> { it.score }.thenBy { it.slot.channelName })
    }
}
