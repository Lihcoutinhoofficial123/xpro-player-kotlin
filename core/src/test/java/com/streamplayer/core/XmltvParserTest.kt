package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class XmltvParserTest {
    @Test
    fun `hora xmltv em utc`() {
        // 2024-01-01 12:00:00 UTC
        assertEquals(1704110400000L, XmltvParser.parseXmltvTime("20240101120000 +0000"))
        assertEquals(1704110400000L, XmltvParser.parseXmltvTime("20240101120000 UTC"))
        assertEquals(1704110400000L, XmltvParser.parseXmltvTime("20240101120000"))
    }

    @Test
    fun `hora xmltv com fuso negativo`() {
        // 12:00 em -0300 = 15:00 UTC
        assertEquals(1704121200000L, XmltvParser.parseXmltvTime("20240101120000 -0300"))
    }

    @Test
    fun `hora invalida vira zero`() {
        assertEquals(0L, XmltvParser.parseXmltvTime(""))
        assertEquals(0L, XmltvParser.parseXmltvTime("abc"))
        assertEquals(0L, XmltvParser.parseXmltvTime("2024"))
    }

    @Test
    fun `parse de guia completo`() {
        val xml =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="globo.br"><display-name>Globo &amp; Cia</display-name></channel>
              <channel id="sbt.br"><display-name>SBT</display-name></channel>
              <programme start="20240101110000 +0000" stop="20240101120000 +0000" channel="globo.br">
                <title>Jornal &lt;da Manhã&gt;</title><desc>Notícias</desc>
              </programme>
              <programme start="20240101120000 +0000" stop="20240101130000 +0000" channel="globo.br">
                <title><![CDATA[Novela das Doze]]></title><desc>Capítulo 5</desc>
              </programme>
              <programme start="20240101130000 +0000" stop="20240101140000 +0000" channel="globo.br">
                <title>Futebol</title><desc>Ao vivo</desc>
              </programme>
            </tv>
            """.trimIndent()
        val guide = XmltvParser.parse(xml)
        assertEquals(2, guide.channels.size)
        assertEquals("Globo & Cia", guide.channels[0].displayName)
        assertEquals(3, guide.programmes.size)
        assertEquals("Jornal <da Manhã>", guide.programmes[0].title)
        assertEquals("Novela das Doze", guide.programmes[1].title)

        val (now, next) = guide.nowNext("globo.br", 1704110400000L) // 12:00 UTC
        assertNotNull(now)
        assertEquals("Novela das Doze", now!!.title)
        assertNotNull(next)
        assertEquals("Futebol", next!!.title)

        val (none, upcoming) = guide.nowNext("sbt.br", 1704110400000L)
        assertNull(none)
        assertNull(upcoming)
    }

    @Test
    fun `entidades numericas`() {
        assertEquals("Açúcar", XmltvParser.decode("A&#231;&#250;car"))
        assertEquals("a & b", XmltvParser.decode("a &amp; b"))
    }
}
