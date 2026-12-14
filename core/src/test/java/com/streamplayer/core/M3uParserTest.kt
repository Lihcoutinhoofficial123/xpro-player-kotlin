package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Test

class M3uParserTest {
    @Test
    fun `parse m3u_plus completo`() {
        val m3u =
            """
            #EXTM3U x-tvg-url="http://h/xmltv.php"
            #EXTINF:-1 tvg-id="globo.br" tvg-logo="http://h/globo.png" group-title="Abertos",Globo HD
            http://h/live/u/p/101.ts
            #EXTINF:-1 tvg-id="" tvg-logo="" group-title="Filmes, Ação",Canal Filme
            #EXTVLCOPT:http-user-agent=Teste
            http://h/movie/u/p/202.mp4

            #EXTINF:-1,Canal Solto
            http://h/live/u/p/103.m3u8
            """.trimIndent()
        val list = M3uParser.parse(m3u)
        assertEquals(3, list.size)
        assertEquals("Globo HD", list[0].name)
        assertEquals("globo.br", list[0].tvgId)
        assertEquals("http://h/globo.png", list[0].logo)
        assertEquals("Abertos", list[0].group)
        assertEquals("http://h/live/u/p/101.ts", list[0].url)
        // grupo com vírgula dentro de aspas não quebra o nome
        assertEquals("Filmes, Ação", list[1].group)
        assertEquals("Canal Filme", list[1].name)
        assertEquals("Canal Solto", list[2].name)
    }

    @Test
    fun `m3u vazio e lixo`() {
        assertEquals(0, M3uParser.parse("").size)
        assertEquals(0, M3uParser.parse("#EXTM3U\n").size)
    }
}
