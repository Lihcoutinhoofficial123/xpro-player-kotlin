package com.streamplayer.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultLabelTest {
    @Test
    fun marksAdultLabels() {
        assertTrue(StreamClassifier.isAdultLabel("ADULTOS +18"))
        assertTrue(StreamClassifier.isAdultLabel("XXX Movies"))
        assertTrue(StreamClassifier.isAdultLabel("Canais Adultos"))
        assertTrue(StreamClassifier.isAdultLabel("Erotic"))
    }

    @Test
    fun doesNotMarkNormalLabels() {
        assertFalse(StreamClassifier.isAdultLabel("Filmes de Ação"))
        assertFalse(StreamClassifier.isAdultLabel("Essex County"))
        assertFalse(StreamClassifier.isAdultLabel("Esportes"))
        assertFalse(StreamClassifier.isAdultLabel(null))
        assertFalse(StreamClassifier.isAdultLabel(""))
    }
}
