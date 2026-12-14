package com.streamplayer.core

import com.streamplayer.core.NavigationPolicy.BackOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Voltar v2.9: aba não empilha (Voltar de aba → Início), tela empilhada
 * volta pra origem, destino já na pilha trunca em vez de duplicar em ciclo.
 */
class NavigationPolicyTest {
    private val home = "home"
    private val tabs = setOf("home", "live", "movies", "series", "sports", "guide", "radio", "favorites")

    private fun tab(
        stack: List<String>,
        destination: String,
    ): List<String> = NavigationPolicy.navigateToTab(home, destination) { it }.also { check(stack.isNotEmpty()) }

    private fun push(
        stack: List<String>,
        destination: String,
    ): List<String> = NavigationPolicy.navigateTo(stack, destination) { it }

    private fun back(stack: List<String>): NavigationPolicy.BackResult<String> =
        NavigationPolicy.back(stack, home, isTab = { it in tabs }) { it }

    @Test
    fun `v2_9 - inicio-filmes-aovivo - voltar cai no inicio nao em filmes`() {
        var stack = listOf(home)
        stack = tab(stack, "movies")
        assertEquals(listOf("home", "movies"), stack)
        stack = tab(stack, "live")
        assertEquals(listOf("home", "live"), stack)
        val result = back(stack)
        assertEquals(listOf("home"), result.stack)
        assertEquals(BackOutcome.POPPED, result.outcome)
    }

    @Test
    fun `v2_9 - no inicio voltar so avisa - nao fecha`() {
        val result = back(listOf(home))
        assertEquals(listOf(home), result.stack)
        assertEquals(BackOutcome.AT_HOME, result.outcome)
        // Tocar na aba Início estando numa aba volta pra [Início].
        assertEquals(listOf(home), tab(listOf("home", "movies"), "home"))
    }

    @Test
    fun `v2_9 - detalhe-ator-mesmo detalhe trunca sem duplicar em ciclo`() {
        var stack = tab(listOf(home), "movies")
        stack = push(stack, "movie:42")
        stack = push(stack, "actor:Fulano")
        assertEquals(listOf("home", "movies", "movie:42", "actor:Fulano"), stack)
        // Relacionados do ator → o MESMO filme: trunca até ele.
        stack = push(stack, "movie:42")
        assertEquals(listOf("home", "movies", "movie:42"), stack)
        // Outro filme do ator empilha normalmente.
        stack = push(stack, "actor:Fulano")
        stack = push(stack, "movie:7")
        assertEquals(listOf("home", "movies", "movie:42", "actor:Fulano", "movie:7"), stack)
    }

    @Test
    fun `v2_9 - configuracoes e busca empilham e voltam pra origem`() {
        var stack = tab(listOf(home), "movies")
        stack = push(stack, "settings")
        stack = push(stack, "search")
        assertEquals(listOf("home", "movies", "settings", "search"), stack)
        stack = back(stack).stack
        assertEquals(listOf("home", "movies", "settings"), stack)
        stack = back(stack).stack
        assertEquals(listOf("home", "movies"), stack)
        // Da aba, Voltar → Início.
        assertEquals(listOf(home), back(stack).stack)
    }

    @Test
    fun `v2_9 - salto automatico guia-busca-favoritos para ao vivo empilha`() {
        // Guia → canal tocando → Ao Vivo empilhado: Voltar devolve o Guia.
        var stack = tab(listOf(home), "guide")
        stack = push(stack, "live")
        assertEquals(listOf("home", "guide", "live"), stack)
        assertEquals(listOf("home", "guide"), back(stack).stack)
        // Busca (empilhada sobre o Início) → Ao Vivo: Voltar devolve a Busca.
        stack = push(listOf(home), "search")
        stack = push(stack, "live")
        assertEquals(listOf("home", "search"), back(stack).stack)
    }

    @Test
    fun `v2_9 - destino igual ao topo nao empilha copia`() {
        val stack = listOf(home, "movies", "movie:42")
        assertEquals(stack, push(stack, "movie:42"))
    }

    @Test
    fun `v2_9 - raiz fora do inicio nao consome o voltar`() {
        val result = back(listOf("profiles"))
        assertEquals(BackOutcome.NOT_CONSUMED, result.outcome)
        assertEquals(listOf("profiles"), result.stack)
    }
}
