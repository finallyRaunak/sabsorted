// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TextFoldingTest {
    private fun words(body: String) = MessageText.of(body).words.map { it.text }

    @Test
    fun `the copy is normalised to NFC`() {
        assertEquals(listOf("caf\u00e9"), words("cafe\u0301"))
    }

    @Test
    fun `Latin letters are lower-cased and the capitals stay in the cased text`() {
        val text = MessageText.of("Your OTP is A7B92K")
        assertEquals(listOf("your", "otp", "is", "a7b92k"), text.words.map { it.text })
        assertEquals("A7B92K", text.words.last().cased)
    }

    @Test
    fun `digits of any script become ASCII digits`() {
        assertEquals(listOf("482915"), words("४८२९१५"))
        assertEquals(listOf("4829"), words("४8\u09e8\uff19"))
        assertEquals(listOf("12"), words("\ud835\udfcf\ud835\udfd0"))
    }

    @Test
    fun `the nukta is removed however it is written`() {
        assertEquals(words("फ"), words("फ\u093c"))
        assertEquals(words("फ"), words("\u095e"))
        assertEquals(words("फ्लाइट"), words("फ़्लाइट"))
        assertEquals(listOf("नरळ"), words("\u0929\u0931\u0934"))
    }

    @Test
    fun `chandrabindu becomes anusvara`() {
        assertEquals(words("कमाएं"), words("कमाएँ"))
    }

    @Test
    fun `zero-width, control and direction characters are removed`() {
        assertEquals(listOf("otp", "482915"), words("O\u200bT\u00adP\u0000 \u202e48\u200d2915\u2069"))
    }

    @Test
    fun `runs of spaces become one space and line breaks are kept as one`() {
        assertEquals("a b\nc", MessageText.of("  a \t\u00a0  b \r\n \n  c\u2028\u000b").cased)
    }

    @Test
    fun `lone surrogates become a space`() {
        assertEquals(listOf("ab", "cd", "ef"), words("\udc00ab\ud800cd\udfff\udfffef\ud800"))
    }

    @Test
    fun `empty and blank bodies have no words`() {
        for (body in listOf("", "   ", "\n\n", "\u200b\u200b", "..!?")) assertEquals(0, MessageText.of(body).words.size)
    }
}
