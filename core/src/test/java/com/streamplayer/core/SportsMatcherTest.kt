package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsMatcherTest {
    private val kickoff = 1_704_110_400_000L // 2024-01-01 12:00 UTC

    private fun slot(
        channel: String,
        title: String,
        desc: String = "",
        start: Long = kickoff - 600_000,
        stop: Long = kickoff + 7_200_000,
        id: String = "1",
    ) = EpgSlot(id, channel, title, desc, start, stop)

    private val match =
        SportsMatch(
            id = "m1",
            homeTeam = "Flamengo",
            awayTeam = "Palmeiras",
            league = "Brasileirao Serie A",
            kickoffMs = kickoff,
        )

    @Test
    fun bothTeamsInTitle_isHighConfidence() {
        val found =
            SportsMatcher.matchChannels(
                match,
                listOf(slot("Premiere", "Brasileirão: Flamengo x Palmeiras — Ao Vivo")),
            )
        assertEquals(1, found.size)
        assertEquals(MatchConfidence.ALTA, found[0].confidence)
    }

    @Test
    fun accentsAndCaseDoNotMatter() {
        val found =
            SportsMatcher.matchChannels(
                match.copy(homeTeam = "São Paulo"),
                listOf(slot("SporTV", "SAO PAULO X PALMEIRAS", id = "2")),
            )
        assertEquals(1, found.size)
        assertEquals(MatchConfidence.ALTA, found[0].confidence)
    }

    @Test
    fun oneTeamInDescription_isMedium() {
        val found =
            SportsMatcher.matchChannels(
                match,
                listOf(slot("ESPN", "Futebol ao vivo", desc = "Hoje tem Flamengo em campo pelo campeonato")),
            )
        assertEquals(1, found.size)
        assertEquals(MatchConfidence.MEDIA, found[0].confidence)
    }

    @Test
    fun genericSportsInWindow_isLow() {
        val found =
            SportsMatcher.matchChannels(
                match,
                listOf(slot("Band Sports", "Futebol ao vivo")),
            )
        assertEquals(1, found.size)
        assertEquals(MatchConfidence.BAIXA, found[0].confidence)
    }

    @Test
    fun outsideWindowAndUnrelated_areExcluded() {
        val found =
            SportsMatcher.matchChannels(
                match,
                listOf(
                    slot("Premiere", "Flamengo x Palmeiras", start = kickoff + 86_400_000, stop = kickoff + 90_000_000, id = "9"),
                    slot("Globo", "Jornal Nacional", id = "10"),
                    slot("HBO", "Filme: A Grande Aposta", id = "11"),
                ),
            )
        assertTrue(found.isEmpty())
    }

    @Test
    fun teamChannelName_counts() {
        val found =
            SportsMatcher.matchChannels(
                match,
                listOf(slot("Palmeiras TV", "Programação do clube")),
            )
        assertEquals(1, found.size)
        // Só o nome do time no nome do canal (35 pts), sem menção no programa = BAIXA.
        assertEquals(MatchConfidence.BAIXA, found[0].confidence)
    }
}
