package com.streamplayer.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TitleCleanerTest {
    @Test
    fun `remove o traco pendurado do caso real da foto`() {
        assertEquals("A Fera do Pântano", TitleCleaner.clean("- A Fera do Pântano"))
    }

    @Test
    fun `titulo limpo nao muda`() {
        assertEquals("Tulsa King", TitleCleaner.clean("Tulsa King"))
        assertEquals("Grêmio", TitleCleaner.clean("Grêmio"))
    }

    @Test
    fun `remove separadores repetidos e espacos das bordas`() {
        assertEquals("Filme X", TitleCleaner.clean("  -  Filme X  "))
        assertEquals("Filme", TitleCleaner.clean("-- Filme"))
        assertEquals("Estreia", TitleCleaner.clean("• Estreia"))
        assertEquals("Estreia", TitleCleaner.clean("—Estreia"))
    }

    @Test
    fun `traco no meio do titulo e preservado`() {
        assertEquals("A - B", TitleCleaner.clean("A - B"))
        assertEquals("Homem-Aranha", TitleCleaner.clean("Homem-Aranha"))
    }

    @Test
    fun `colapsa espacos internos e tolera vazio`() {
        assertEquals("Um Dois", TitleCleaner.clean("Um   Dois"))
        assertEquals("", TitleCleaner.clean(""))
        assertEquals("", TitleCleaner.clean(null))
        assertEquals("", TitleCleaner.clean("-"))
    }
}
