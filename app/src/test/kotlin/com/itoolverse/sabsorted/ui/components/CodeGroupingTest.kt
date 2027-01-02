package com.itoolverse.sabsorted.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeGroupingTest {
    @Test
    fun `six digits are shown in two groups of three`() = assertEquals("482 915", groupCode("482915"))

    @Test
    fun `eight digits are shown in two groups of four`() = assertEquals("4829 1537", groupCode("48291537"))

    @Test
    fun `four digits stay whole`() = assertEquals("4829", groupCode("4829"))

    @Test
    fun `other lengths stay whole`() {
        listOf("", "482", "48291", "4829153", "482915370").forEach { assertEquals(it, groupCode(it)) }
    }

    @Test
    fun `codes with letters stay whole`() {
        listOf("A82915", "AB12CD34").forEach { assertEquals(it, groupCode(it)) }
    }

    @Test
    fun `a code is spoken one character at a time`() {
        assertEquals("4 8 2 9 1 5", spokenCode("482915"))
        assertEquals("A 8 2", spokenCode("A82"))
    }
}
