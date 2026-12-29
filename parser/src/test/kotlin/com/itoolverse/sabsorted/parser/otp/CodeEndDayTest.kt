// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

/** When a stated end falls on another day, has two units, or is one of several lengths. */
class CodeEndDayTest {
    private val arrival = at("2026-12-29T10:00")

    private fun at(local: String) = LocalDateTime.parse(local).atZone(INDIA).toInstant()

    /** Each case is what follows the code, and the end; a null end is one that is not stated. */
    private fun ends(vararg cases: Pair<String, String?>) {
        val wrong =
            cases.indices.filter { case ->
                val (tail, end) = cases[case]
                val code = found("OTP is 338812 $tail", arrival).codes.single()
                val expected = end?.let(::at) ?: arrival.plusSeconds(24 * 60 * 60)
                code.expiresAt != expected || code.expiryStated != (end != null)
            }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a date or a day beside the time is used`() =
        ends(
            "and valid until 18:30 on 30 Dec" to "2026-12-30T18:30",
            "valid until 11:00 AM tomorrow" to "2026-12-30T11:00",
            "expires at 8 pm tomorrow" to "2026-12-30T20:00",
            "valid till 6 pm, 31 Dec" to "2026-12-31T18:00",
            "valid till 30 Dec 18:30" to "2026-12-30T18:30",
            "valid till tomorrow 6 pm" to "2026-12-30T18:00",
            "valid till 18:30 today" to "2026-12-29T18:30",
            "कल शाम 6 बजे तक मान्य" to "2026-12-30T18:00",
        )

    @Test
    fun `a day that cannot be read for sure states no end`() =
        ends(
            "valid till 18:30 on Friday" to null,
            "valid till 18:30 on 30th" to null,
            "valid till 6 pm next day" to null,
            "valid till 18:30 on 28 Dec" to null,
            "valid till 18:30 on 30 June" to null,
        )

    @Test
    fun `other ends stay as they were`() =
        ends(
            "valid till 18:30" to "2026-12-29T18:30",
            "valid till 09:00" to "2026-12-30T09:00",
            "for txn on 29 Dec, valid till 18:30" to "2026-12-29T18:30",
            "valid till 18:30. Sale ends tomorrow" to "2026-12-29T18:30",
            "valid till 18:30 on this device" to "2026-12-29T18:30",
            "valid till 18:30 IST" to "2026-12-29T18:30",
            "valid for 10 minutes" to "2026-12-29T10:10",
            "valid for 2 hours. 30 minutes wait" to "2026-12-29T12:00",
        )

    @Test
    fun `two units add up`() =
        ends(
            "valid for 2 hours 30 minutes" to "2026-12-29T12:30",
            "valid for 1 hour 30 mins" to "2026-12-29T11:30",
            "valid for 1 hour and 30 minutes" to "2026-12-29T11:30",
            "valid for 5 minutes 30 seconds" to "2026-12-29T10:05:30",
            "2 घंटे 30 मिनट तक वैध" to "2026-12-29T12:30",
            "valid for 10 minutes 2 attempts" to "2026-12-29T10:10",
        )

    @Test
    fun `the length in the sentence with the code word wins`() {
        val codes = found("The offer is valid for 10 minutes. OTP 338812 valid for 30 minutes", arrival).codes
        assertEquals(at("2026-12-29T10:30"), codes.single().expiresAt)
        val apart = found("Your OTP is 338812. It is valid for 10 minutes", arrival).codes
        assertEquals(at("2026-12-29T10:10"), apart.single().expiresAt)
    }
}
