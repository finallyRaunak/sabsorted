// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CodeValidityTest {
    private fun check(vararg cases: Pair<String, Long?>) {
        val wrong =
            cases.indices.filter { at ->
                val (words, seconds) = cases[at]
                val code = found("482915 is your OTP. $words").codes.single()
                val expected = ARRIVAL.plus(Duration.ofSeconds(seconds ?: DAY))
                code.expiresAt != expected || code.expiryStated != (seconds != null)
            }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `stated validity is read in English`() =
        check(
            "Valid for 5 minutes" to 300L,
            "Valid for the next 10 mins" to 600L,
            "Valid upto 3 min" to 180L,
            "Valid up to 2 hours" to 7200L,
            "Valid for 1800 seconds" to 1800L,
            "Expires in 15 minutes" to 900L,
            "Valid for 10mins" to 600L,
            "It will expire in 5 minutes" to 300L,
            "Expire in 5 minutes" to 300L,
            "Valid for only 5 minutes" to 300L,
        )

    @Test
    fun `stated validity is read in Hindi and Hinglish`() =
        check(
            "यह १० मिनट के लिए मान्य है" to 600L,
            "5 मिनट तक वैध" to 300L,
            "2 घंटे के लिए मान्य" to 7200L,
            "10 minute tak valid hai" to 600L,
        )

    @Test
    fun `a time of day is the first such time after arrival`() =
        check(
            "Valid till 14:30" to 2 * HOUR + HOUR / 2,
            "Valid till 11:00" to 23 * HOUR,
            "Valid until 2:30 PM" to 2 * HOUR + HOUR / 2,
            "Not valid after 14:30" to 2 * HOUR + HOUR / 2,
            "Expires at 14:30" to 2 * HOUR + HOUR / 2,
            "14:30 तक मान्य" to 2 * HOUR + HOUR / 2,
            "14:30 tak valid" to 2 * HOUR + HOUR / 2,
        )

    @Test
    fun `a time already passed at arrival is tomorrow`() {
        val arrival = Instant.parse("2026-11-10T09:10:00Z")
        val code = found("482915 is your OTP, valid till 14:30", arrival).codes.single()
        assertEquals(Instant.parse("2026-11-11T09:00:00Z"), code.expiresAt)
    }

    @Test
    fun `nothing stated or nothing sensible is a day, not stated`() =
        check(
            "Thank you" to null,
            "Valid for 0 minutes" to null,
            "Valid for 999999999999 minutes" to null,
            "Valid till 27 Dec" to null,
            "Offer valid for 2 days" to null,
        )

    private companion object {
        const val HOUR = 3600L
        const val DAY = 24 * HOUR
    }
}
