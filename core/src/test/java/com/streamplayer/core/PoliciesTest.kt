package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoliciesTest {
    // ---------- Contas (máx. 5, upsert por host+usuário) ----------

    @Test
    fun `contas - upsert atualiza a senha sem duplicar`() {
        val a = SavedAccount("https://h", "u", "p1")
        val (l1, i1) = AccountsPolicy.upsert(emptyList(), a)
        assertEquals(1, l1.size)
        assertEquals(0, i1)
        val (l2, i2) = AccountsPolicy.upsert(l1, a.copy(pass = "p2"))
        assertEquals(1, l2.size)
        assertEquals("p2", l2[i2].pass)
    }

    @Test
    fun `contas - sexta conta expulsa a mais antiga`() {
        var list = emptyList<SavedAccount>()
        for (n in 1..6) {
            val (nl, _) = AccountsPolicy.upsert(list, SavedAccount("https://h", "u$n", "p"))
            list = nl
        }
        assertEquals(5, list.size)
        assertEquals("u2", list.first().user)
        assertEquals("u6", list.last().user)
    }

    // ---------- Cache de séries (TTL 7d, máx. 24, escopo por conta) ----------

    private fun entry(
        ts: Long,
        host: String = "https://h",
        user: String = "u",
    ) = SeriesCacheEntry(ts, host, user, mapOf("1" to listOf(SlimEpisode("E1", "http://x/1.mp4"))))

    @Test
    fun `series cache - frescor e escopo`() {
        val now = 1_700_000_000_000L
        val e = entry(now - 1000)
        assertTrue(SeriesCachePolicy.isFresh(e, now))
        assertTrue(SeriesCachePolicy.visibleFor(e, "https://h", "u"))
        assertFalse(SeriesCachePolicy.visibleFor(e, "https://h", "outro"))
        assertFalse(SeriesCachePolicy.isFresh(entry(now - SeriesCachePolicy.TTL_MS - 1), now))
    }

    @Test
    fun `series cache - poda por idade e por quantidade`() {
        val now = 1_700_000_000_000L
        var cache = emptyMap<String, SeriesCacheEntry>()
        for (n in 1..30) {
            cache = SeriesCachePolicy.put(cache, "$n", entry(now - (30 - n) * 1000L))
        }
        assertEquals(SeriesCachePolicy.MAX_ITEMS, cache.size)
        assertFalse(cache.containsKey(SeriesCachePolicy.key("1"))) // mais antiga saiu
        assertTrue(cache.containsKey(SeriesCachePolicy.key("30")))
        val pruned = SeriesCachePolicy.prune(cache + (SeriesCachePolicy.key("velha") to entry(now - SeriesCachePolicy.TTL_MS - 5)), now)
        assertFalse(pruned.containsKey(SeriesCachePolicy.key("velha")))
    }

    // ---------- Controle parental ----------

    @Test
    fun `parental - hash e verificacao`() {
        val hash = ParentalGate.hashPin("1234", "salto")
        assertEquals(64, hash.length)
        assertTrue(ParentalGate.verify("1234", "salto", hash))
        assertFalse(ParentalGate.verify("9999", "salto", hash))
        assertFalse(ParentalGate.verify("1234", "outro-salto", hash))
        assertTrue(ParentalGate.isValidPinFormat("1234"))
        assertFalse(ParentalGate.isValidPinFormat("12a4"))
        assertFalse(ParentalGate.isValidPinFormat("123"))
    }

    // ---------- Classificação de stream ----------

    @Test
    fun `classifier - tipos e ids`() {
        assertEquals(StreamKind.LIVE, StreamClassifier.classify("http://h/live/u/p/1.m3u8"))
        assertEquals(StreamKind.MOVIE, StreamClassifier.classify("http://h/movie/u/p/2.mkv"))
        assertEquals(StreamKind.SERIES, StreamClassifier.classify("http://h/series/u/p/3.mp4"))
        assertEquals(StreamKind.MOVIE, StreamClassifier.classify("http://h/algum/arquivo.avi"))
        assertEquals("55", StreamClassifier.streamIdFromUrl("http://h/movie/u/p/55.mkv"))
        assertEquals("7", StreamClassifier.streamIdFromUrl("http://h/live/u/p/7.m3u8?x=1"))
        assertEquals("mkv", StreamClassifier.extFromUrl("http://h/a/b.mkv?token=1"))
        assertEquals("", StreamClassifier.extFromUrl("http://h/a/b"))
        assertEquals("http://h/live/u/p/1.m3u8", StreamClassifier.tsToM3u8("http://h/live/u/p/1.ts"))
    }
}
