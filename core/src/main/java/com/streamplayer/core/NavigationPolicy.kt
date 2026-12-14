package com.streamplayer.core

/**
 * Política de pilha de navegação (v2.9) — PURA, testável sem Android.
 *
 * DEFEITO da v2.8: `navigateTo` empilhava TUDO, inclusive as abas da barra
 * de seções. Início → Filmes → Ao Vivo, e o Voltar caía em Filmes (refazia
 * o passeio pelas abas) em vez de voltar pro Início. Detalhe → ator → mesmo
 * detalhe empilhava duplicata em ciclo (Voltar andava em círculo).
 *
 * Regras novas:
 * - ABA (barra de seções): a pilha vira [Início] ou [Início, aba]. Trocar de
 *   aba não empilha; Voltar de uma aba cai no Início; no Início, só avisa.
 * - TELA EMPILHADA (detalhe, ator, Configurações, Busca, Downloads…):
 *   empilha sobre a origem e o Voltar devolve a origem. Saltos automáticos
 *   (Guia/Busca/Favoritos → Ao Vivo) também empilham, pra voltar pra origem.
 * - DESTINO JÁ NA PILHA (por identidade: filme pelo id, série pelo id, ator
 *   pelo nome): trunca até ele em vez de empilhar duplicata em ciclo.
 */
object NavigationPolicy {
    /** Resultado de um passo de Voltar. */
    enum class BackOutcome {
        /** Desempilhou uma tela (ou caiu da aba pro Início). */
        POPPED,

        /** Já está no Início: não fecha o app, só avisa (regra do Willian). */
        AT_HOME,

        /** Raiz fora do Início (ex.: Perfis): nada a desempilhar. */
        NOT_CONSUMED,
    }

    data class BackResult<T>(
        val stack: List<T>,
        val outcome: BackOutcome,
    )

    /**
     * Toque numa aba da barra de seções: pilha = [Início] (se a aba é o
     * Início) ou [Início, aba]. Qualquer tela empilhada por cima some —
     * aba é troca de seção, não passeio empilhado.
     */
    fun <T> navigateToTab(
        home: T,
        tab: T,
        keyOf: (T) -> String,
    ): List<T> = if (keyOf(tab) == keyOf(home)) listOf(home) else listOf(home, tab)

    /**
     * Tela empilhada: se a identidade já está na pilha, trunca até ela
     * (com a instância nova no topo — nome/capa frescos); senão empilha.
     * Destino igual ao topo não muda nada.
     */
    fun <T> navigateTo(
        stack: List<T>,
        destination: T,
        keyOf: (T) -> String,
    ): List<T> {
        val key = keyOf(destination)
        val existing = stack.indexOfFirst { keyOf(it) == key }
        return when {
            existing == stack.lastIndex -> stack
            existing >= 0 -> stack.take(existing) + destination
            else -> stack + destination
        }
    }

    /**
     * Um passo de Voltar: desempilha; na raiz, Início avisa e não fecha;
     * raiz de aba solta (não deveria existir com [navigateToTab]) cai pro
     * Início; outra raiz (Perfis) não consome.
     */
    fun <T> back(
        stack: List<T>,
        home: T,
        isTab: (T) -> Boolean,
        keyOf: (T) -> String,
    ): BackResult<T> {
        if (stack.size > 1) return BackResult(stack.dropLast(1), BackOutcome.POPPED)
        val top = stack.firstOrNull() ?: return BackResult(stack, BackOutcome.NOT_CONSUMED)
        return when {
            keyOf(top) == keyOf(home) -> BackResult(stack, BackOutcome.AT_HOME)
            isTab(top) -> BackResult(listOf(home), BackOutcome.POPPED)
            else -> BackResult(stack, BackOutcome.NOT_CONSUMED)
        }
    }
}
