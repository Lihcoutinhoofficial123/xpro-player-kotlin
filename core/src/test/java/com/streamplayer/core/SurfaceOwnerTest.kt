package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regressão dos defeitos provados na v2.1: duas superfícies disputando o
 * mesmo ExoPlayer — a escondida roubava o vídeo da tela cheia (frame
 * congelado + som) e, na saída, apagava o vídeo do player pequeno.
 * Com dono único, quem não é dono nunca anexa nem limpa a saída alheia.
 */
class SurfaceOwnerTest {
    @Test
    fun `primeiro anexo nao tem dono anterior pra desanexar`() {
        val owner = SurfaceOwner()
        assertNull(owner.bind(1))
        assertEquals(1, owner.owner())
    }

    @Test
    fun `tela cheia assume - player pequeno e o anterior a desanexar`() {
        val owner = SurfaceOwner()
        owner.bind(1) // player pequeno do detalhe
        // Ao abrir a tela cheia, ela assume e o pequeno sai ANTES.
        assertEquals(1, owner.bind(2))
        assertEquals(2, owner.owner())
    }

    @Test
    fun `superficie velha destruida nao limpa a saida do dono atual`() {
        val owner = SurfaceOwner()
        owner.bind(1)
        owner.bind(2) // tela cheia assumiu
        // O player pequeno (escondido) é destruído/reage depois: não mexe.
        assertFalse(owner.unbind(1))
        assertEquals(2, owner.owner())
    }

    @Test
    fun `voltar da tela cheia - pequeno reassume e a cheia nao apaga depois`() {
        val owner = SurfaceOwner()
        owner.bind(1) // pequeno
        owner.bind(2) // tela cheia
        // No retorno, o pequeno reassume ANTES de a view cheia ser liberada.
        assertEquals(2, owner.bind(1))
        // A liberação tardia da tela cheia não pode apagar o vídeo do pequeno.
        assertFalse(owner.unbind(2))
        assertEquals(1, owner.owner())
    }

    @Test
    fun `dono saindo limpa a saida`() {
        val owner = SurfaceOwner()
        owner.bind(7)
        assertTrue(owner.unbind(7))
        assertNull(owner.owner())
    }

    @Test
    fun `reanexar o mesmo dono nao devolve anterior`() {
        val owner = SurfaceOwner()
        owner.bind(3)
        assertNull(owner.bind(3))
        assertEquals(3, owner.owner())
    }

    @Test
    fun `v2_3 - superficie so anexa com a anfitria retomada`() {
        // Saindo da tela cheia, o detalhe recompõe ANTES de a MainActivity
        // retomar: anexar aí roubava o vídeo pra superfície inválida e
        // congelava o renderer. O anexo espera o ON_RESUME.
        assertFalse(SurfaceBindPolicy.shouldAttach(active = true, hostResumed = false))
        assertTrue(SurfaceBindPolicy.shouldAttach(active = true, hostResumed = true))
        // Inativa (tela cheia aberta) nunca anexa, mesmo retomada.
        assertFalse(SurfaceBindPolicy.shouldAttach(active = false, hostResumed = true))
        assertFalse(SurfaceBindPolicy.shouldAttach(active = false, hostResumed = false))
    }

    @Test
    fun `v2_3 - pausar a anfitria nao desanexa - PiP continua com video`() {
        assertFalse(SurfaceBindPolicy.shouldDetachOnHostPause())
    }
}
