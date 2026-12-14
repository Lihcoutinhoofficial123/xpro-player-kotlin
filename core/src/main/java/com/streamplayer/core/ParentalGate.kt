package com.streamplayer.core

import java.security.MessageDigest

/**
 * Controle parental: o PIN nunca é guardado em texto puro — só o hash SHA-256 com sal.
 * A verificação compara hashes (tempo quase constante).
 */
object ParentalGate {
    fun hashPin(
        pin: String,
        salt: String,
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$salt::$pin".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun verify(
        pin: String,
        salt: String,
        expectedHash: String,
    ): Boolean {
        if (expectedHash.isEmpty()) return false
        val actual = hashPin(pin, salt)
        if (actual.length != expectedHash.length) return false
        var diff = 0
        for (i in actual.indices) diff = diff or (actual[i].code xor expectedHash[i].code)
        return diff == 0
    }

    fun isValidPinFormat(pin: String): Boolean = pin.length in 4..8 && pin.all { it.isDigit() }
}
