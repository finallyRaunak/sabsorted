// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.QuickCheck
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import com.itoolverse.sabsorted.parser.sorting.ARRIVAL as SORTED_AT

/** A code in two halves is offered whole or not at all, also where the second half looks like a year. */
class CodeHalvesTest {
    private fun quickly(body: String): QuickCheck = sorter.quickCheck(SERVICE, body, SORTED_AT, ZONE)

    private fun assertBoth(vararg cases: Pair<String, String>) {
        assertCodes(*cases)
        val wrong =
            cases.indices.filter { at ->
                quickly(cases[at].first).codes.codes.joinToString(" ") { it.value } != cases[at].second
            }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong quick cases")
    }

    @Test
    fun `a hyphenated pair of equal halves is one code`() =
        assertBoth(
            "Your 8-digit OTP is 4532-2026. Valid for 5 minutes." to "45322026",
            "Your OTP is 4532-2026." to "45322026",
            "आपका ओटीपी ४५३२-२०२६ है।" to "45322026",
            "आपका 8 अंकों का ओटीपी 4532-2026 है।" to "45322026",
            "Aapka OTP 4532-2026 hai." to "45322026",
            "Your OTP is 4532–2026." to "45322026",
            "Your OTP is 2025-2026." to "20252026",
        )

    @Test
    fun `a stated length decides which joining is right`() =
        assertBoth(
            "Your 8-digit OTP is 4532 2026" to "45322026",
            "Your 8 digit OTP is 4532 2026 Demo Bank" to "45322026",
            "Your 8-digit OTP is 4532\n2026" to "45322026",
            "Your 8-digit OTP is 4532 - 2026." to "45322026",
            "आपका 8 अंकों का ओटीपी ४५३२ २०२६ है।" to "45322026",
            "Your 4-digit OTP is 4532 2026" to "4532",
            "Your 4-digit OTP is 4532-2026" to "4532",
            "Your 8-digit OTP is 48291 573." to "",
            "Your 8-digit OTP is 4532. Valid for 5 minutes." to "4532",
        )

    @Test
    fun `a year stays apart only where a name or a month says it is one`() =
        assertBoth(
            "Your OTP is 4532 2026." to "45322026",
            "आपका ओटीपी 4532 2026 है।" to "45322026",
            "Your OTP is 4532 2026 is valid for 5 minutes." to "45322026",
            "Your OTP is 5521 2026 Demo Bank" to "5521",
            "Your OTP is 5521 2026, DEMO BANK" to "5521",
            "Your OTP is 5521 2026 डेमो बैंक" to "5521",
            "Your OTP is 5521 2026 Dec statement" to "5521",
        )

    @Test
    fun `a date after a code is no second half of it`() =
        assertBoth(
            "Your OTP is 4417 2026-12-29" to "4417",
            "OTP 4417 2026-12-29 10:00:00" to "4417",
            "Your OTP is 4417 2026/12/29 10:00" to "4417",
            "Your OTP is 4417 29/12/2026" to "4417",
            "आपका ओटीपी 4417 2026-12-29" to "4417",
            "Your 8-digit OTP is 4532-2026. Sent 2026-12-29" to "45322026",
            "Your 8-digit OTP is 4532 2026 on 29/12/2026" to "45322026",
        )

    @Test
    fun `numbers that are two things stay two`() =
        assertBoth(
            "Your OTP is 5521 2026 Demo Bank. Keep your 8 digit customer number ready." to "5521",
            "Your OTP is 4417, 2026" to "4417",
            "Your OTP is 4417. 2026 Demo Bank" to "4417",
            "Login OTP 4417 for FY 2025-2026" to "4417",
            "Your OTP is 4417 or 5521" to "4417 5521",
            "Your OTP is 4532\n2026 Demo Bank" to "4532",
            "Your OTP is 482 915." to "482915",
            "Your OTP is 4532. Card ending 1234-5678." to "4532",
        )
}
