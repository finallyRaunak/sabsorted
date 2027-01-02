package com.itoolverse.sabsorted.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class OneLineTest {
    @Test
    fun `line breaks become one space`() {
        assertEquals("Dear customer, your bill", oneLine("Dear customer,\n\nyour bill"))
        assertEquals("one two three", oneLine("one\r\ntwo\rthree"))
    }

    @Test
    fun `every kind of white space counts, and runs become one space`() =
        assertEquals("a b c d e f", oneLine("a \t b\u00A0\u00A0c\u2028d\u2029\u0085e\u3000f"))

    @Test
    fun `the ends are trimmed`() = assertEquals("Second line", oneLine("\n  Second line \n"))

    @Test
    fun `nothing but white space is empty`() {
        listOf("", " ", "\n\n", "\u00A0\t").forEach { assertEquals("", oneLine(it)) }
    }

    @Test
    fun `other text stays as it is`() {
        listOf("घर पहुँच कर फ़ोन करना", "₹1,240 at Green Leaf", "a\u200Db").forEach { assertEquals(it, oneLine(it)) }
    }
}
