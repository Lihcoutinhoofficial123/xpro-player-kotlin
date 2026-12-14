package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivationCodeTest {
    @Test
    fun `gera 6 caracteres do charset`() {
        var i = 0
        val code = ActivationCode.generate { bound -> (i++ * 7) % bound }
        assertEquals(6, code.length)
        assertTrue(code.all { it in ActivationCode.CHARSET })
    }

    @Test
    fun `charset nao tem caracteres confusos`() {
        for (bad in listOf('I', 'L', 'O', '0', '1')) {
            assertFalse("charset não devia ter $bad", bad in ActivationCode.CHARSET)
        }
        assertEquals(31, ActivationCode.CHARSET.length)
    }

    @Test
    fun `validacao do codigo`() {
        assertTrue(ActivationCode.isValid("ABC234"))
        assertFalse(ActivationCode.isValid("ABC23")) // curto
        assertFalse(ActivationCode.isValid("ABC2345")) // longo
        assertFalse(ActivationCode.isValid("ABCIO1")) // fora do charset
        assertFalse(ActivationCode.isValid(null))
    }

    @Test
    fun `limpeza do codigo do vendedor`() {
        assertEquals("ABC234", ActivationCode.sanitizeSellerInput("abc234"))
        assertEquals("ABC234", ActivationCode.sanitizeSellerInput("WILLTV-ABC234"))
        assertEquals("ABC234", ActivationCode.sanitizeSellerInput(" willtv abc 234 "))
        assertEquals("", ActivationCode.sanitizeSellerInput(null))
    }

    @Test
    fun `dados do qr`() {
        assertEquals("WILLTV-ABC234", ActivationCode.qrData("ABC234"))
    }
}
