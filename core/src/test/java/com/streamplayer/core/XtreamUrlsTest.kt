package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XtreamUrlsTest {
    @Test
    fun `host curto ganha https e perde a barra final`() {
        assertEquals("https://vokis.online", XtreamUrls.normalizeHostInput("vokis.online"))
        assertEquals("https://vokis.online", XtreamUrls.normalizeHostInput("  vokis.online/  "))
        assertEquals("https://vokis.online:8080", XtreamUrls.normalizeHostInput("vokis.online:8080"))
    }

    @Test
    fun `esquema digitado e respeitado`() {
        assertEquals("http://srv.local:8080", XtreamUrls.normalizeHostInput("http://srv.local:8080/"))
        assertEquals("https://srv.com", XtreamUrls.normalizeHostInput("https://srv.com"))
    }

    @Test
    fun `host vazio continua vazio`() {
        assertEquals("", XtreamUrls.normalizeHostInput(""))
        assertEquals("", XtreamUrls.normalizeHostInput(null))
        assertEquals("", XtreamUrls.normalizeHostInput("   "))
    }

    @Test
    fun `candidatos incluem a variante http quando https`() {
        assertEquals(listOf("https://a.com", "http://a.com"), XtreamUrls.hostCandidates("https://a.com"))
        assertEquals(listOf("http://a.com"), XtreamUrls.hostCandidates("http://a.com"))
    }

    @Test
    fun `urls de stream seguem o padrao xtream`() {
        assertEquals(
            "https://h.com/live/user/pass/123.m3u8",
            XtreamUrls.liveUrl("https://h.com", "user", "pass", "123"),
        )
        assertEquals(
            "https://h.com/movie/user/pass/55.mkv",
            XtreamUrls.movieUrl("https://h.com", "user", "pass", "55", "mkv"),
        )
        assertEquals(
            "https://h.com/movie/user/pass/55.mp4",
            XtreamUrls.movieUrl("https://h.com", "user", "pass", "55", null),
        )
        assertEquals(
            "https://h.com/movie/user/pass/55.mkv",
            XtreamUrls.movieUrl("https://h.com", "user", "pass", "55", ".mkv"),
        )
        assertEquals(
            "https://h.com/series/user/pass/99.mp4",
            XtreamUrls.seriesUrl("https://h.com", "user", "pass", "99", "mp4"),
        )
    }

    @Test
    fun `api base codifica credenciais`() {
        val url = XtreamUrls.actionUrl("https://h.com", "u s", "p&ss", "get_live_streams")
        assertTrue(url.startsWith("https://h.com/player_api.php?username=u%20s&password=p%26ss"))
        assertTrue(url.endsWith("&action=get_live_streams"))
    }

    @Test
    fun `catchup url igual ao v41`() {
        assertEquals(
            "https://h.com/timeshift/u/p/90/2026-12-10:14-30/77.m3u8",
            XtreamUrls.catchupUrl("https://h.com", "u", "p", "77", 90, "2026-12-10:14-30"),
        )
        // duração mínima de 1 minuto
        assertEquals(
            "https://h.com/timeshift/u/p/1/2026-12-10:14-30/77.m3u8",
            XtreamUrls.catchupUrl("https://h.com", "u", "p", "77", 0, "2026-12-10:14-30"),
        )
    }

    @Test
    fun `xmltv url`() {
        assertEquals(
            "https://h.com/xmltv.php?username=u&password=p",
            XtreamUrls.xmltvUrl("https://h.com", "u", "p"),
        )
    }
}
