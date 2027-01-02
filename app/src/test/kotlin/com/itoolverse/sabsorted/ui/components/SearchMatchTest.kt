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

    @Test
    fun `an empty text never fails`() = assertEquals("", highlighted("", listOf(0..3), style).text)
}
