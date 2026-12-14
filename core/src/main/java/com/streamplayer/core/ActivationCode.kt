package com.streamplayer.core

/**
 * Código de ativação por QR — PROTOCOLO EXATO do ecossistema X Pro (não mudar):
 * - 6 caracteres do charset abaixo (sem I, L, O, 0, 1 — pra não confundir na foto).
 * - O QR carrega o texto "WILLTV-<CODE>".
 * - O cliente consulta GET /activations/<CODE>.json no Firebase RTDB a cada 3s por até 10 min.
 * - O vendedor grava PUT com {"h","u","p","ts"}; o cliente, ao receber, APAGA o nó e entra sozinho.
 */
object ActivationCode {
    const val CHARSET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val LENGTH = 6
    const val QR_PREFIX = "WILLTV-"
    const val POLL_INTERVAL_MS = 3_000L
    const val POLL_TIMEOUT_MS = 10 * 60 * 1_000L

    /** Gera um código. [nextInt] injetável pra teste (passe um Random seguro na UI). */
    fun generate(nextInt: (bound: Int) -> Int): String {
        val sb = StringBuilder(LENGTH)
        repeat(LENGTH) { sb.append(CHARSET[nextInt(CHARSET.length)]) }
        return sb.toString()
    }

    fun qrData(code: String): String = QR_PREFIX + code

    fun isValid(code: String?): Boolean = code != null && code.length == LENGTH && code.all { it in CHARSET }

    /**
     * Limpa o código digitado pelo vendedor (espelho do app atual):
     * maiúsculas, só letras/números, remove o prefixo WILLTV se ele colar o texto do QR.
     */
    fun sanitizeSellerInput(raw: String?): String {
        var s = (raw ?: "").uppercase().filter { it.isLetterOrDigit() }
        if (s.startsWith("WILLTV")) s = s.substring("WILLTV".length)
        return s
    }
}
