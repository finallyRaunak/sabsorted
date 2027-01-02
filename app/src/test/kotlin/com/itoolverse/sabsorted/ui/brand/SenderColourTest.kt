package com.itoolverse.sabsorted.ui.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderColourTest {
    @Test
    fun `a name always has the same colour`() {
        // String.hashCode is fixed by its contract, so these hold on every phone.
        assertEquals(Math.floorMod("nila bank".hashCode(), 5), senderColourIndex("Nila Bank"))
        assertEquals(senderColourIndex("Nila Bank"), senderColourIndex("  nILA bANK "))
    }

    @Test
    fun `a negative hash still gives a colour`() {
        // Its plain remainder is below zero.
        assertTrue("jan seva".hashCode() % 5 < 0)
        assertEquals(1, senderColourIndex("jan seva"))
        assertTrue(senderColourIndex("") in 0..4)
    }

    @Test
    fun `names are spread over all five colours`() {
        val first = listOf("Asha", "Bharat", "Charu", "Dev", "Esha", "Farid", "Gita", "Hari", "Isha", "Jai")
        val last = listOf("Nila", "Mehta", "Rao", "Sen", "Das", "Iyer", "Khan", "Bose", "Nair", "Jain")
        val names = first.flatMap { one -> last.flatMap { two -> listOf("$one $two", "$two Stores $one") } }
        assertEquals(200, names.toSet().size)

        val counts = names.groupingBy(::senderColourIndex).eachCount()

        assertEquals((0..4).toSet(), counts.keys)
        assertTrue("$counts", counts.values.all { it >= names.size / 10 })
    }
}
