// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WordTest {
    private fun words(body: String) = MessageText.of(body).words.map { it.text }

    @Test
    fun `a word is a run of letters, combining marks and digits`() {
        assertEquals(listOf("आपका", "ओटीपी", "a7b92k", "19nov26"), words("आपका ओटीपी: A7B92K (19NOV26)_"))
    }

    @Test
    fun `the slash in a slash c stays inside one word and other slashes split`() {
        assertEquals(listOf("a/c", "no"), words("A/C no."))
        assertEquals(listOf("27", "12", "26"), words("27/12/26"))
        assertEquals(listOf("data", "calls"), words("data/calls"))
    }

    @Test
    fun `a comma or point between digits stays inside one word`() {
        assertEquals(listOf("5,000.00", "then", "7", "x"), words("5,000.00, then 7.x"))
    }

    @Test
    fun `an apostrophe between letters stays inside one word`() {
        assertEquals(listOf("ward's", "don't", "quoted"), words("ward's don\u2019t 'quoted'"))
    }

    @Test
    fun `a percent sign after a number stays inside the word`() {
        assertEquals(listOf("50%", "off", "25%", "x"), words("50% off 25% x%"))
    }

    @Test
    fun `a masked number is one word with its stars`() {
        assertEquals(listOf("xx4821", "**4821", "xx**12", "bold", "123"), words("XX4821 **4821 XX**12 **bold** *123#"))
    }

    @Test
    fun `hyphens split words`() {
        assertEquals(listOf("18", "11", "26", "one", "time", "g", "482915"), words("18-11-26 one-time G-482915"))
    }

    @Test
    fun `symbols are not words but are seen between words`() {
        val text = MessageText.of("code: (482915)")
        assertEquals(": (", text.between(0, 1))
        assertEquals("", text.between(1, 0))
    }

    @Test
    fun `offsets point into the cased text`() {
        val text = MessageText.of("Pay  Rs. 500 to Nila")
        for (word in text.words) assertEquals(word.cased, text.cased.substring(word.start, word.end))
    }

    private fun sentences(body: String) = MessageText.of(body).words.map { it.sentence }

    @Test
    fun `a sentence ends at a line break`() {
        assertEquals(listOf(0, 1), sentences("one\ntwo"))
    }

    @Test
    fun `a sentence ends at a stop followed by a space or the end`() {
        assertEquals(listOf(0, 1, 2, 3, 4), sentences("a. b! c? d। e."))
        assertEquals(listOf(0, 0, 0, 0), sentences("a.b c?d"))
    }

    @Test
    fun `the point after a short form does not end a sentence`() {
        for (short in "rs re no dr mr mrs ms st ref avl bal acct txn रु".split(" ")) {
            assertEquals(listOf(0, 0), sentences("$short. x"), short)
        }
        assertEquals(listOf(0, 0, 0), sentences("Paid Rs. 500 today"))
        assertEquals(listOf(0, 1), sentences("rsx. y"))
    }

    @Test
    fun `words between matches counts the words in the gap`() {
        assertEquals(0, wordsBetween(Match(0, 1), Match(2, 2)))
        assertEquals(0, wordsBetween(Match(0, 3), Match(2, 5)))
        assertEquals(2, wordsBetween(Match(0, 1), Match(4, 4)))
        assertEquals(2, wordsBetween(Match(4, 4), Match(0, 1)))
    }

    @Test
    fun `a long text is cut back to the last space before the limit`() {
        val text = MessageText.of("abcd ".repeat(799) + "1234567 " + "x ".repeat(500))
        assertTrue(text.cut)
        assertEquals("abcd", text.words.last().text)
        assertEquals(799, text.words.size)
        assertEquals(759, text.codesUntil)
    }

    @Test
    fun `a text that is not cut may offer any word as a code`() {
        val text = MessageText.of("a b c")
        assertEquals(false, text.cut)
        assertEquals(3, text.codesUntil)
        assertEquals(false, MessageText.of("a".repeat(MessageText.READ_LIMIT)).cut)
    }

    @Test
    fun `a finished last sentence keeps its words for codes`() {
        for (end in listOf(". ", "\n", " \n ")) {
            val text = MessageText.of("abcd ".repeat(799) + "ab" + end + "y".repeat(100))
            assertEquals(text.words.size, text.codesUntil)
        }
    }

    @Test
    fun `only the unfinished last sentence loses its end`() {
        val text = MessageText.of("abcd ".repeat(795) + "ab. 1234 " + "y".repeat(100))
        assertEquals(text.words.size - 1, text.codesUntil)
    }

    @Test
    fun `a long run without a space is never cut inside a word`() {
        for (body in listOf("7".repeat(100_000), "a".repeat(100_000), "क".repeat(100_000))) {
            val text = MessageText.of(body)
            assertTrue(text.cut)
            assertEquals(0, text.words.size)
            assertEquals(0, text.codesUntil)
        }
        assertEquals(listOf("hi"), words("hi " + "7".repeat(100_000)))
    }

    @Test
    fun `hostile text is read in little time`() {
        val bodies =
            listOf(
                "7,".repeat(100_000),
                "**".repeat(100_000),
                "Rs 1 ".repeat(20_000),
                "1 rs ".repeat(20_000),
                "a\u0301\u0316".repeat(30_000),
                "\ud800".repeat(100_000),
                "\u200b".repeat(100_000),
            )
        val start = System.nanoTime()
        for (body in bodies) MessageText.of(body)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
    }

    @Test
    fun `the point after a rupee marker written after the number does not end a sentence`() {
        for (body in listOf("500 Rs. only", "Sirf 500 रु. में पाएं", "500rs. only", "500 rs. only")) {
            assertEquals(setOf(0), sentences(body).toSet(), body)
        }
        assertEquals(listOf(0, 1), sentences("500 rupees. ok"))
    }

    @Test
    fun `offsets hold with Devanagari, digits outside the basic plane and a dotted capital I`() {
        val text = MessageText.of("आपका \ud835\udfcf\ud835\udfd0 \u0130NDIA फ़ोन ₹ ५०० OK")
        assertEquals(listOf("आपका", "12", "india", "फोन", "₹ 500", "ok"), text.words.map { it.text })
        for (word in text.words) {
            assertEquals(word.cased, text.cased.substring(word.start, word.end))
            assertEquals(word.text.length, word.cased.length)
        }
    }
}
