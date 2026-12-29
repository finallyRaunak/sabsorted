// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OverdueAndCashTest {
    @Test
    fun `the overdue part is the bill, not the whole that is outstanding`() {
        val cases =
            listOf(
                "Loan EMI: overdue amount of Rs 6,200. Total outstanding Rs 1,45,000" to 620_000L,
                "Your loan has an overdue of Rs 6,200. Total outstanding Rs 1,45,000" to 620_000L,
                "Card overdue amt: Rs 6,200, total due Rs 9,000, pay now" to 620_000L,
                "Your loan EMI of Rs 500 is due on 5 Jan" to 50_000L,
                "Your card overdue is Rs 500. Total due Rs 900" to 50_000L,
                "Your card total due is Rs 9,000, minimum due Rs 450" to 900_000L,
                "Bill of Rs 700 is overdue. Late fee Rs 100" to 70_000L,
                "Total outstanding Rs 1,45,000 on your loan, pay by 5 Jan" to 14_500_000L,
                "Your loan is overdue. Outstanding Rs 1,45,000" to 14_500_000L,
            )
        val wrong = cases.indices.filter { money(cases[it].first).amountPaise != cases[it].second }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `cash taken at a machine has no payee`() {
        val cases =
            listOf(
                "Rs 2,000 withdrawn from a/c XX4821 from ATM at MG ROAD" to null,
                "Rs 2,000 withdrawn at ATM at MG ROAD from a/c XX4821" to null,
                "Cash withdrawal of Rs 2,000 from a/c XX4821 at SECTOR 5 ATM" to null,
                "Rs 2,000 spent on card XX4821 at KARTLY" to "KARTLY",
                "Rs 2,000 debited from a/c XX4821 to Meena" to "Meena",
                "Rs 2,000 paid to KARTLY from a/c XX4821" to "KARTLY",
                "Rs 2,000 spent on card XX4821 at MG ROAD STORES. Not you? Block at any ATM" to "MG ROAD STORES",
                "Rs 2,000 withdrawn from a/c XX4821 at KARTLY STORES" to "KARTLY STORES",
                "Rs 2,000 debited from a/c XX4821 to Ravi. Withdraw cash free at any ATM" to "Ravi",
            )
        val wrong = cases.indices.filter { money(cases[it].first).payee != cases[it].second }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }
}
