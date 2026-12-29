// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A number is grouped the Indian way or the international way throughout (RULE-8). */
class AmountGroupingTest {
    private fun paise(body: String) = MessageText.of(body).words.mapNotNull { it.amount?.paise }

    private fun assertPaise(vararg cases: Pair<String, Long?>) {
        val wrong = cases.indices.filter { paise(cases[it].first) != listOfNotNull(cases[it].second) }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `mixed grouping is no amount`() =
        assertPaise(
            "Rs 1,234,56,789 debited" to null,
            "Rs 12,345,67,890.50" to null,
            "INR 1,23,456,789" to null,
            "₹1,23,45,678,900" to null,
            "रु 1,234,56,789" to null,
            "123,45,678 rupaye" to null,
        )

    @Test
    fun `either grouping alone is read`() =
        assertPaise(
            "Rs 1,000" to 1_000_00L,
            "Rs 12,000" to 12_000_00L,
            "Rs 100,000" to 100_000_00L,
            "Rs 1,24,500.75" to 1_24_500_75L,
            "Rs 12,34,567" to 12_34_567_00L,
            "Rs 1,00,00,000" to 1_00_00_000_00L,
            "Rs 1,234,567.50" to 1_234_567_50L,
            "Rs 123,456,789" to 123_456_789_00L,
            "रु 1,23,456" to 1_23_456_00L,
            "Rs 124500" to 1_24_500_00L,
        )
}
