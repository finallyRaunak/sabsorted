package com.itoolverse.sabsorted.ui.components

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchMatchTest {
    private val style = SpanStyle(fontWeight = FontWeight.Bold)
    private val text = "Debited at Green Leaf Cafe"

    private fun marked(vararg ranges: IntRange): List<String> {
        val result = highlighted(text, ranges.toList(), style)
        assertEquals(text, result.text)
        assertEquals(List(result.spanStyles.size) { style }, result.spanStyles.map { it.item })
        return result.spanStyles.map { text.substring(it.start, it.end) }
    }

    @Test
    fun `a range is marked to its last letter`() = assertEquals(listOf("Green Leaf"), marked(11..20))

    @Test
    fun `no range marks nothing`() = assertEquals(emptyList<String>(), marked())

    @Test
    fun `unsorted ranges are put in order`() = assertEquals(listOf("Debited", "Cafe"), marked(22..25, 0..6))

    @Test
    fun `overlapping and touching ranges become one`() {
        assertEquals(listOf("Green Leaf"), marked(11..15, 14..20))
        assertEquals(listOf("Green Leaf"), marked(11..15, 16..20))
        assertEquals(listOf("Green Leaf"), marked(11..20, 13..14))
    }

    @Test
    fun `ranges beyond the text are cut to it or left out`() {
        assertEquals(listOf("Debited"), marked(-5..6))
        assertEquals(listOf("Cafe"), marked(22..400))
        assertEquals(emptyList<String>(), marked(40..50, -9..-1, IntRange.EMPTY, IntRange(5, 2)))
        assertEquals(listOf(text), marked(Int.MIN_VALUE..Int.MAX_VALUE))
    }

    private fun markedIn(
        words: String,
        found: String,
        at: Int = words.indexOf(found),
    ) = highlighted(words, listOf(at until at + found.length), style)
        .spanStyles
        .map { words.substring(it.start, it.end) }

    @Test
    fun `a letter is marked with its vowel sign`() = assertEquals(listOf("कि"), markedIn("किताब", "क"))

    @Test
    fun `a conjunct is marked whole from either end`() {
        assertEquals(listOf("क्ष"), markedIn("क्षमा", "क"))
        assertEquals(listOf("क्ष"), markedIn("क्षमा", "ष"))
        assertEquals(listOf("क्\u200Dष"), markedIn("क्\u200Dषमा", "क"))
    }

    @Test
    fun `half an emoji is widened to the whole one`() {
        assertEquals(listOf("\uD83D\uDE00"), markedIn("ok \uD83D\uDE00!", "\uD83D"))
        assertEquals(listOf("\uD83D\uDE00"), markedIn("ok \uD83D\uDE00!", "\uDE00"))
    }

    @Test
    fun `an emoji made of several is marked whole`() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(listOf(family), markedIn("our $family here", "\uD83D\uDC69"))
        val waving = "\uD83D\uDC4B\uD83C\uDFFD"
        assertEquals(listOf(waving), markedIn("$waving hi", "\uD83D\uDC4B"))
    }

    @Test
    fun `one flag of two is marked whole and alone`() {
        val india = "\uD83C\uDDEE\uD83C\uDDF3"
        val nepal = "\uD83C\uDDF3\uD83C\uDDF5"
        val words = india + nepal
        assertEquals(listOf(nepal), markedIn(words, "\uD83C\uDDF5", at = words.length - 2))
    }

    @Test
    fun `plain letters are marked as asked`() = assertEquals(listOf("ree"), markedIn(text, "ree"))

    @Test
    fun `an empty text never fails`() = assertEquals("", highlighted("", listOf(0..3), style).text)
}
