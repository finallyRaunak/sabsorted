// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnNumbersTest {
    private val own = OwnNumbers(listOf("+915550000009"))

    @Test
    fun theOwnNumberIsKnownHoweverItIsWritten() {
        listOf(
            "+915550000009",
            "+91 5550000009",
            "00915550000009",
            "915550000009",
            "05550000009",
            "5550000009",
            "(555) 000-0009",
            "insert-address-token",
        ).forEachIndexed { index, address -> assertTrue("way $index", own.isOwn(address)) }
    }

    @Test
    fun anotherCountryCodeIsAnotherNumber() {
        assertFalse("with a plus", own.isOwn("+445550000009"))
        assertFalse("with 00", own.isOwn("00445550000009"))
    }

    @Test
    fun anOwnNumberWithoutACountryCodeIsComparedByItsLastTenDigits() {
        val bare = OwnNumbers(listOf("05550000009"))

        assertTrue(bare.isOwn("+915550000009"))
        assertTrue(bare.isOwn("+445550000009"))
        assertFalse(bare.isOwn("+915550000001"))
    }

    @Test
    fun anythingElseIsNotTheOwnNumber() {
        assertFalse(own.isOwn("5550000001"))
        assertFalse(own.isOwn("AX-650001"))
        assertFalse(own.isOwn(""))
        assertFalse(OwnNumbers(listOf("", "AX-DEMOCO")).isOwn("AX-DEMOCO"))
        assertFalse(OwnNumbers().isOwn("5550000009"))
        assertTrue(OwnNumbers().isOwn("insert-address-token"))
    }

    @Test
    fun itDoesNotShowItsNumbers() {
        assertEquals("OwnNumbers(content hidden)", own.toString())
    }
}
