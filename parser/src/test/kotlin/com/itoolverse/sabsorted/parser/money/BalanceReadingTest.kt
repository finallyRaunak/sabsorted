// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What an account holds, what it may spend, and what is only owed. Figures are in paise. */
class BalanceReadingTest {
    /** Each case is a message with its amount, balance and limit. */
    private fun reads(vararg cases: Pair<String, List<Long?>>) {
        val wrong =
            cases.indices.filter {
                val read = money(cases[it].first)
                listOf(read.amountPaise, read.balancePaise, read.availableLimitPaise) != cases[it].second
            }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    private val held = listOf(null, 1_234_055L, null)

    @Test
    fun `an amount still owed is no balance`() =
        reads(
            "Balance of Rs 3,000 is due on 5 Jan." to listOf(300_000L, null, null),
            "Balance Rs 3,000 due by 5 Jan" to listOf(300_000L, null, null),
            "Balance Rs 3,000 pending" to listOf(300_000L, null, null),
            "Remaining balance Rs 3,000 due on loan" to listOf(300_000L, null, null),
            "Your loan balance is Rs 3,45,000" to listOf(34_500_000L, null, null),
            "Balance Rs 3,000 बकाया" to listOf(300_000L, null, null),
            "Balance Rs 3,000 bakaya hai" to listOf(300_000L, null, null),
            "Balance Rs 3,000 payable on 5 Jan" to listOf(300_000L, null, null),
            "Balance on card XX4821 is Rs 5,000. Bill due on 5 Jan" to listOf(500_000L, null, null),
        )

    @Test
    fun `a balance label reaches its figure`() =
        reads(
            "Available balance in your a/c XX4821 is Rs 12,340.55" to held,
            "Available balance as on 28 Dec is Rs 12,340.55" to held,
            "Balance in A/c XX4821: Rs 12,340.55" to held,
            "Balance of a/c XX4821 as on 28-12-26 is Rs 12,340.55" to held,
            "a/c XX4821: Rs 12,340.55 balance hai" to held,
            "आपके खाते XX4821 में शेष ₹12,340.55" to held,
            "Your prepaid balance is Rs 12,340.55" to held,
            "Balance on your card XX4821 is Rs 12,340.55" to held,
            "Balance on your prepaid card XX4821 is Rs 12,340.55. Bill payments are free" to held,
            "Available limit on your card XX4821 is Rs 12,340.55" to listOf(null, null, 1_234_055L),
            "Your credit limit has been increased to Rs 2,00,000" to listOf(null, null, null),
            "Credit limit on card XX4821 raised from Rs 50,000 to Rs 2,00,000" to listOf(null, null, null),
        )

    @Test
    fun `other figures stay as they were`() =
        reads(
            "Rs 500 debited from a/c XX4821. Balance in a/c XX4821 is Rs 12,340.55" to
                listOf(50_000L, 1_234_055L, null),
            "Balance Rs 12,340.55, due amount of your card is nil" to held,
            "Balance Rs 12,340.55 due to a reversal" to held,
            "EMI paid from loan a/c. Balance Rs 12,340.55" to held,
            "Low balance in your a/c XX4821, Rs 500 could not be paid" to listOf(50_000L, null, null),
            "Balance alert for a/c XX4821, recharge of Rs 299 done" to listOf(29_900L, null, null),
            "Outstanding balance on card XX4821 is Rs 5,000" to listOf(500_000L, null, null),
            "Your limit of Rs 5,000 per day is set on card XX4821" to listOf(500_000L, null, null),
        )
}
