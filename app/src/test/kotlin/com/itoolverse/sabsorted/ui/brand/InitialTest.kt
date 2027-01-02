package com.itoolverse.sabsorted.ui.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class InitialTest {
    @Test
    fun `the first letter, upper-cased`() {
        assertEquals("N", initialOf("Nila Bank"))
        assertEquals("N", initialOf("nila"))
        assertEquals("E", initialOf(" 7Eleven"))
        assertEquals("R", initialOf("\uD83D\uDE00 Ravi"))
    }

    @Test
    fun `a name with no letter has none`() {
        assertNull(initialOf("+91 00000 41872"))
        assertNull(initialOf(""))
        assertNull(initialOf("   "))
        assertNull(initialOf("\uD83D\uDE00"))
        // A vowel sign with no consonant, and a letter that draws as nothing.
        assertNull(initialOf("\u093F"))
        assertNull(initialOf("\u3164"))
    }

    @Test
    fun `a Devanagari letter keeps its signs`() {
        assertEquals("कि", initialOf("किरण"))
        assertEquals("हिं", initialOf("हिंदी"))
        assertEquals("ज\u093C", initialOf("ज\u093Cरा"))
    }

    @Test
    fun `a conjunct stays whole, with no lone half sign`() {
        assertEquals("श्री", initialOf("श्री"))
        assertEquals("क्षि", initialOf("क्षितिज"))
        assertEquals("प्र", initialOf("प्रकाश"))
        // A half form asked for with a joiner belongs to the letter after it.
        assertEquals("क्\u200Dष", initialOf("क्\u200Dष"))
        // A non-joiner asks for the two to stand apart.
        assertEquals("क्", initialOf("क्\u200Cष"))
        assertEquals("क्", initialOf("क् ष"))
    }

    @Test
    fun `a conjunct stays whole in Kannada`() {
        assertEquals("ಶ್ರೀ", initialOf("ಶ್ರೀನಿವಾಸ"))
    }

    @Test
    fun `a conjunct stays whole in Gurmukhi`() {
        assertEquals("ਪ੍ਰੀ", initialOf("ਪ੍ਰੀਤ"))
    }

    @Test
    fun `a conjunct stays whole in Tamil`() {
        assertEquals("ஸ்ரீ", initialOf("ஸ்ரீதர்"))
    }

    @Test
    fun `a conjunct stays whole in Sinhala, with its joiner inside`() {
        assertEquals("ශ්\u200Dරී", initialOf("ශ්\u200Dරී ලංකා"))
    }

    @Test
    fun `a sign written as a letter is not an initial`() {
        assertEquals("N", initialOf("\u02BCNila"))
        // Arabic tatweel only stretches a line.
        assertEquals("\u0645", initialOf("\u0640\u0645\u062D"))
        assertNull(initialOf("\u0640"))
    }

    @Test
    fun `a joiner with nothing to join is dropped`() {
        assertEquals("A", initialOf("a\u200D\uD83D\uDE00"))
        assertEquals("क्", initialOf("क्\u200D"))
    }

    @Test
    fun `a letter and its accent are one`() {
        assertEquals("E\u0301", initialOf("e\u0301cole"))
        assertEquals("É", initialOf("école"))
    }

    @Test
    fun `upper case is kept to one character and does not follow the phone's language`() {
        assertEquals("ß", initialOf("ßa"))
        val usual = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr"))
        try {
            assertEquals("I", initialOf("ink"))
        } finally {
            Locale.setDefault(usual)
        }
    }

    @Test
    fun `a letter outside the first plane is not cut in half`() {
        assertEquals("\uD835\uDC9C", initialOf("\uD835\uDC9Cbc"))
    }
}
