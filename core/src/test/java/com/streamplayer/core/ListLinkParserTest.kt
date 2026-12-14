package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Espelho da suíte Rooibos ParseListLink.spec.bs do canal Roku (mesmos casos),
 * rodando sobre a implementação Kotlin do :core.
 */
class ListLinkParserTest {
    @Test
    fun `extrai host com porta, usuario e senha de link get php completo`() {
        val r = ListLinkParser.parse("http://host.tv:8080/get.php?username=u&password=p&type=m3u_plus")
        assertEquals("http://host.tv:8080", r?.host)
        assertEquals("u", r?.user)
        assertEquals("p", r?.pass)
    }

    @Test
    fun `decodifica percentuais do usuario e da senha`() {
        val r = ListLinkParser.parse("http://h.tv/get.php?username=user%40exemplo.com&password=p%3Dss")
        assertEquals("http://h.tv", r?.host)
        assertEquals("user@exemplo.com", r?.user)
        assertEquals("p=ss", r?.pass)
    }

    @Test
    fun `extrai as credenciais com os parametros fora de ordem`() {
        val r = ListLinkParser.parse("http://h.tv/get.php?type=m3u&password=segredo&username=ze")
        assertEquals("ze", r?.user)
        assertEquals("segredo", r?.pass)
    }

    @Test
    fun `senha contendo igual volta inteira`() {
        val r = ListLinkParser.parse("http://h.tv/get.php?username=u&password=ab=cd")
        assertEquals("ab=cd", r?.pass)
    }

    @Test
    fun `preserva https e a porta`() {
        val r = ListLinkParser.parse("https://h.tv:8443/get.php?username=u&password=p")
        assertEquals("https://h.tv:8443", r?.host)
    }

    @Test
    fun `link sem esquema assume http`() {
        val r = ListLinkParser.parse("host.tv/get.php?username=u&password=p")
        assertEquals("http://host.tv", r?.host)
        assertEquals("u", r?.user)
        assertEquals("p", r?.pass)
    }

    @Test
    fun `link m3u sem credenciais so extrai o host`() {
        val r = ListLinkParser.parse("http://host.tv/lista.m3u")
        assertEquals("http://host.tv", r?.host)
        assertEquals("", r?.user)
        assertEquals("", r?.pass)
    }

    @Test
    fun `host curto e host com porta sem parametros nao sao link`() {
        assertNull(ListLinkParser.parse("painel.tv"))
        assertNull(ListLinkParser.parse("http://painel.tv:8080"))
        assertNull(ListLinkParser.parse(""))
        assertNull(ListLinkParser.parse(null))
    }

    @Test
    fun `resolve usa o link colado no campo do servidor`() {
        val r = ListLinkParser.resolve("http://h.tv/get.php?username=u&password=p", "outro", "outra")
        assertEquals("http://h.tv", r?.host)
        assertEquals("u", r?.user)
        assertEquals("p", r?.pass)
    }

    @Test
    fun `resolve usa o link colado no campo do usuario`() {
        val r = ListLinkParser.resolve("h.tv", "http://h.tv/get.php?username=u&password=p", "")
        assertEquals("http://h.tv", r?.host)
        assertEquals("u", r?.user)
        assertEquals("p", r?.pass)
    }

    @Test
    fun `resolve sem link devolve null`() {
        assertNull(ListLinkParser.resolve("painel.tv", "usuario", "senha"))
    }
}
