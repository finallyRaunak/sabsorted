// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextRulesTest {
    @Test
    fun `pieces join back and never cut a code point`() {
        // "क्षि" is one syllable of four code points; the emoji is one code point of two chars.
        listOf("क्षि", "😀", "a😀").forEach { unit ->
            val text = unit.repeat(1_500)
            val pieces = splitForAlerts(text)

            assertEquals(text, pieces.joinToString(""))
            assertTrue(pieces.all { it.length <= 1_024 })
            assertTrue(pieces.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        }
        assertEquals(listOf("x".repeat(1_023), "😀"), splitForAlerts("x".repeat(1_023) + "😀"))
        assertEquals(listOf(""), splitForAlerts(""))
    }

    @Test
    fun `a code is 4 to 8 digits near OTP`() {
        assertTrue(looksLikeCode("OTP: 1234"))
        assertTrue(looksLikeCode("12345678 is your otp"))
        assertFalse(looksLikeCode("123456789 is your OTP"))
        assertFalse(looksLikeCode("OTP 123"))
        assertFalse(looksLikeCode("pay 123456 today"))
        assertFalse(looksLikeCode("OTP " + "word ".repeat(20) + "1234"))
    }

    @Test
    fun `an arrival time is given once, and a corrected clock has no lasting effect`() {
        val times = ArrivalTimes()

        assertEquals(listOf(5L, 6L, 7L), List(3) { times.next(5) })
        assertEquals(900L, times.next(900))
        assertEquals(8L, times.next(5))
    }

    @Test
    fun `no text of a message is in toString`() {
        val message = sms("secret body", sender = "secret sender")

        listOf(message, HeldSms(message, false, false, "1"), StoredSms(1, message)).forEach {
            assertFalse("secret" in it.toString())
        }
    }
}
