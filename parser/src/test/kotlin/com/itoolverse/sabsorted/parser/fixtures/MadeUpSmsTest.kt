// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class MadeUpSmsTest {
    @Test
    fun `defaults are complete and obviously made up`() {
        val sms = madeUpSms()

        assertEquals("AX-DEMOCO-S", sms.sender)
        assertEquals("Made-up test message.", sms.body)
        assertEquals(1_767_225_600_000, sms.receivedAtMillis)
        assertEquals(0, sms.simSlot)
    }

    @Test
    fun `every field can be replaced`() {
        val sms =
            madeUpSms {
                sender = phoneSender(7)
                body = "Lunch at one?"
                receivedAtMillis = 42
                simSlot = 1
            }

        assertEquals("+915550000007", sms.sender)
        assertEquals("Lunch at one?", sms.body)
        assertEquals(42, sms.receivedAtMillis)
        assertEquals(1, sms.simSlot)
    }

    @Test
    fun `toString shows neither sender nor body`() {
        val sms =
            madeUpSms {
                sender = "AX-SECRET-T"
                body = "hidden words"
            }

        assertFalse(sms.toString().contains("SECRET"))
        assertFalse(sms.toString().contains("hidden words"))
    }

    @Test
    fun `a marker is placed in the body even when the body is set afterwards`() {
        lateinit var marker: String

        val sms =
            madeUpSms {
                marker = marker()
                body = "Parcel is on the way."
            }

        assertEquals("Parcel is on the way. $marker", sms.body)
    }

    @Test
    fun `markers are unique single words`() {
        lateinit var first: String
        lateinit var second: String
        lateinit var third: String

        madeUpSms {
            first = marker()
            second = marker()
        }
        madeUpSms { third = marker() }

        assertEquals(3, setOf(first, second, third).size)
        assertTrue(listOf(first, second, third).all { it.matches(Regex("zq[a-z]{6}")) })
        assertNotEquals(first, third)
    }

    @Test
    fun `a marker never has a digit, so it cannot pass for a code, and stays unique`() {
        val markers = mutableListOf<String>()

        madeUpSms { repeat(20_000) { markers.add(marker()) } }

        assertTrue(markers.none { marker -> marker.any(Char::isDigit) })
        assertTrue(markers.all { it.length == 8 })
        assertEquals(markers.size, markers.toSet().size)
    }

    @ParameterizedTest
    @CsvSource(
        "PROMOTIONAL, AX-DEMOCO-P",
        "SERVICE, AX-DEMOCO-S",
        "TRANSACTIONAL, AX-DEMOCO-T",
        "GOVERNMENT, AX-DEMOCO-G",
    )
    fun `business sender ends with the letter of its type`(
        type: SenderType,
        expected: String,
    ) {
        assertEquals(expected, businessSender("DEMOCO", type))
    }

    @Test
    fun `business sender can have another prefix, digits only and no ending`() {
        assertEquals("VM-000123-P", businessSender("000123", SenderType.PROMOTIONAL, prefix = "VM"))
        assertEquals("AX-DEMOCO", businessSender("DEMOCO", type = null))
    }

    @ParameterizedTest
    @CsvSource("0, +915550000000", "42, +915550000042", "99999, +915550099999")
    fun `phone sender cannot be a real Indian number`(
        n: Int,
        expected: String,
    ) {
        assertEquals(expected, phoneSender(n))
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 100_000])
    fun `phone sender rejects numbers outside the never-valid range`(n: Int) {
        assertThrows(IllegalArgumentException::class.java) { phoneSender(n) }
    }

    @ParameterizedTest
    @CsvSource("0, +447700900000", "42, +447700900042", "999, +447700900999")
    fun `foreign sender stays in the range kept for drama`(
        n: Int,
        expected: String,
    ) {
        assertEquals(expected, foreignSender(n))
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 1_000])
    fun `foreign sender rejects numbers outside that range`(n: Int) {
        assertThrows(IllegalArgumentException::class.java) { foreignSender(n) }
    }
}
