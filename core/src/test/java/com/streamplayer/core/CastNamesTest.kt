package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Elenco igual ao v41 (parseCast): vírgulas, limpeza, teto de 12. */
class CastNamesTest {
    @Test
    fun `texto do painel vira nomes limpos`() {
        assertEquals(
            listOf("Ana Souza", "Bruno Lima", "Carla Reis"),
            CastNames.parse("Ana Souza, Bruno Lima ,Carla Reis"),
        )
    }

    @Test
    fun `vazio e nulo nao tem elenco`() {
        assertTrue(CastNames.parse(null).isEmpty())
        assertTrue(CastNames.parse("").isEmpty())
        assertTrue(CastNames.parse(" , , ").isEmpty())
    }

    @Test
    fun `teto de 12 atores igual ao v41`() {
        val cast = (1..20).joinToString(",") { "Ator $it" }
        assertEquals(12, CastNames.parse(cast).size)
        assertEquals("Ator 12", CastNames.parse(cast).last())
    }

    @Test
    fun `inicial da bola`() {
        assertEquals("A", CastNames.initial("ana souza"))
        assertEquals("B", CastNames.initial(" Bruno"))
        assertEquals("A", CastNames.initial(""))
    }

    @Test
    fun `paleta cicla de 5 em 5`() {
        assertEquals(CastNames.ballColors(0), CastNames.ballColors(5))
        assertEquals(CastNames.ballColors(1), CastNames.ballColors(6))
    }

    @Test
    fun `filmografia casa nome exato sem caixa`() {
        assertTrue(CastNames.hasActor("Ana Souza, Bruno Lima", "bruno lima"))
        assertFalse(CastNames.hasActor("Ana Souza, Bruno Lima", "Bruno"))
        assertFalse(CastNames.hasActor(null, "Ana Souza"))
    }
}
