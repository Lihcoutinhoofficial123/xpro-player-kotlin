package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.3 — dados/contas/listas: vencimento, fontes, M3U genérico e sync. */
class DadosContasListasTest {
    @Test
    fun `exp_date epoch em segundos, ms, data e vazio`() {
        assertEquals(1735689600L, XtreamUrls.parseExpDateEpochSeconds("1735689600"))
        assertEquals(1735689600L, XtreamUrls.parseExpDateEpochSeconds("1735689600000"))
        assertEquals(1798761599L, XtreamUrls.parseExpDateEpochSeconds("2026-12-31 23:59:59"))
        assertNull(XtreamUrls.parseExpDateEpochSeconds(null))
        assertNull(XtreamUrls.parseExpDateEpochSeconds(""))
        assertNull(XtreamUrls.parseExpDateEpochSeconds("0"))
        assertNull(XtreamUrls.parseExpDateEpochSeconds("sem vencimento"))
    }

    @Test
    fun `fonte da conta pelo host salvo`() {
        assertEquals(AccountSource.XTREAM, AccountsPolicy.sourceOf("https://servidor.tv:8080"))
        assertEquals(AccountSource.STALKER, AccountsPolicy.sourceOf(AccountsPolicy.stalkerHost("http://portal.tv/c")))
        assertEquals("http://portal.tv/c", AccountsPolicy.stalkerPortal("stalker:http://portal.tv/c"))
        assertEquals(AccountSource.M3U_URL, AccountsPolicy.sourceOf(AccountsPolicy.m3uHost("https://x.tv/lista.m3u")))
        assertEquals("https://x.tv/lista.m3u", AccountsPolicy.m3uPlaylistUrl("m3u:https://x.tv/lista.m3u"))
        assertEquals(AccountSource.M3U_LOCAL, AccountsPolicy.sourceOf(AccountsPolicy.m3uLocalHost("abc123")))
        assertEquals("abc123", AccountsPolicy.m3uLocalHash("m3u-local:abc123"))
    }

    @Test
    fun `link m3u generico nao confunde com m3u completo do painel`() {
        assertTrue(ListLinkParser.isGenericPlaylistUrl("https://x.tv/listas/canais.m3u"))
        assertTrue(ListLinkParser.isGenericPlaylistUrl("http://x.tv/canais.m3u8?token=abc"))
        assertFalse(
            ListLinkParser.isGenericPlaylistUrl("http://x.tv/get.php?username=u&password=p&type=m3u_plus"),
        )
        assertFalse(ListLinkParser.isGenericPlaylistUrl("https://x.tv/lista.m3u?username=u&password=p"))
        assertFalse(ListLinkParser.isGenericPlaylistUrl("servidor.tv:8080"))
        assertTrue(ListLinkParser.looksLikeM3uText("#EXTM3U\n#EXTINF:-1,Canal\nhttp://x.tv/1.ts"))
        assertFalse(ListLinkParser.looksLikeM3uText("servidor.tv"))
    }

    @Test
    fun `m3u generico classifica ao vivo filme e serie`() {
        val m3u =
            """
            #EXTM3U x-tvg-url="https://x.tv/guia.xml"
            #EXTINF:-1 tvg-id="globo.br" tvg-logo="https://x.tv/g.png" group-title="Abertos",- Globo HD
            https://x.tv/live/globo.m3u8
            #EXTINF:5400 group-title="Filmes | Ação",Um Filme Qualquer
            https://x.tv/filmes/um-filme.mp4
            #EXTINF:-1 group-title="Séries",Minha Série S02 E03
            https://x.tv/series/minha-serie-s02e03.mkv
            #EXTINF:-1 group-title="Documentários",Outro Título 1x05
            https://x.tv/doc/outro.mkv
            """.trimIndent()
        val playlist = M3uParser.parsePlaylist(m3u)
        assertEquals("https://x.tv/guia.xml", playlist.epgUrl)
        assertEquals(4, playlist.entries.size)
        // Título limpo, sem "- " pendurado.
        assertEquals("Globo HD", playlist.entries[0].name)
        assertEquals("globo.br", playlist.entries[0].tvgId)
        assertEquals(StreamKind.LIVE, M3uClassifier.classify(playlist.entries[0]))
        assertEquals(StreamKind.MOVIE, M3uClassifier.classify(playlist.entries[1]))
        assertEquals(StreamKind.SERIES, M3uClassifier.classify(playlist.entries[2]))
        assertEquals(StreamKind.SERIES, M3uClassifier.classify(playlist.entries[3]))
        val ref = M3uClassifier.episodeRef("Minha Série S02 E03")
        assertEquals("Minha Série", ref?.seriesName)
        assertEquals(2, ref?.season)
        assertEquals(3, ref?.episode)
    }

    @Test
    fun `sync mais recente vence por item`() {
        val local =
            listOf(
                SyncFavorite("h|u", "live", "1", "Canal", addedAtMs = 100),
                SyncFavorite("h|u", "movie", "2", "Filme", addedAtMs = 100),
            )
        val remote =
            listOf(
                SyncFavorite("h|u", "live", "1", "Canal Renomeado", addedAtMs = 200),
                SyncFavorite("h|u", "series", "3", "Série", addedAtMs = 50),
            )
        val merged = SyncPolicy.mergeFavorites(local, remote)
        assertEquals(3, merged.size)
        assertEquals("Canal Renomeado", merged.first { it.itemId == "1" }.name)

        val resumeLocal = listOf(SyncResume("h|u", "movie", "2", name = "Filme", positionMs = 10, updatedAtMs = 100))
        val resumeRemote = listOf(SyncResume("h|u", "movie", "2", name = "Filme", positionMs = 99, updatedAtMs = 300))
        assertEquals(99L, SyncPolicy.mergeResume(resumeLocal, resumeRemote).single().positionMs)
        assertTrue(SyncPolicy.remoteSettingsWin(100, 200))
        assertFalse(SyncPolicy.remoteSettingsWin(200, 200))
    }
}
