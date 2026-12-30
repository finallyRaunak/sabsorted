package com.itoolverse.sabsorted.data.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SimCountriesTest {
    @Test
    fun aCountryIsTwoCapitalLettersOrNone() {
        assertEquals("IN", countryCodeOf(" in "))
        listOf(null, "", "ind", "1n").forEach { assertNull(countryCodeOf(it)) }
    }

    @Test
    fun whetherASimIsAbroadIsUnknownWhenTheSimsAre() {
        assertNull(anyAbroadOf(null))
        assertEquals(false, anyAbroadOf(emptyList()))
        assertEquals(false, anyAbroadOf(listOf("in", "")))
        assertEquals(true, anyAbroadOf(listOf("in", "gb")))
    }
}
