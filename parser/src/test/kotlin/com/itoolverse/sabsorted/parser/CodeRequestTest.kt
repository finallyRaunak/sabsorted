// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A code that asks to approve a payment records no movement of money. */
class CodeRequestTest {
    private fun moved(body: String): Pair<MoneyDirection?, Boolean> {
        val result = sorted(SERVICE, body)
        return result.money.direction to (Tag.DEBIT in result.tags || Tag.CREDIT in result.tags)
    }

    @Test
    fun `a payment that a code is asked for has no direction`() {
        val bodies =
            listOf(
                "OTP 662310 for purchase of INR 2,499.00 at KARTLY on card XX9012.",
                "Use OTP 662310 for txn of Rs 2,499 on card XX9012.",
                "OTP is 662310 for withdrawal of Rs 2,499 from a/c XX4821.",
                "662310 is your OTP for a transaction of Rs 2,499 on card XX9012.",
                "Enter OTP 662310 to complete the payment of Rs 2,499 from a/c XX4821.",
            )
        bodies.forEachIndexed { case, body ->
            assertEquals(null to false, moved(body), "case $case")
            assertEquals(249_900L, sorted(SERVICE, body).money.amountPaise, "case $case")
        }
    }

    @Test
    fun `the payee of the request stays`() {
        val body = "OTP 662310 for purchase of INR 2,499.00 at KARTLY on card XX9012."
        assertEquals("KARTLY", sorted(SERVICE, body).money.payee)
    }

    @Test
    fun `money that moved keeps its direction`() {
        val bodies =
            listOf(
                "Rs 2,499 debited from a/c XX4821. Never share your OTP.",
                "Transaction of Rs 2,499 on card XX9012, do not share OTP with anyone.",
                "OTP based purchase of Rs 2,499 done on card XX9012.",
                "Use OTP 662310 for txn of Rs 2,499. Rs 2,499 debited from a/c XX4821.",
                "Rs 2,499 debited from a/c XX4821 for OTP verified payment.",
                "Your transaction of Rs 2,499 on card XX9012 was approved with OTP.",
                "A purchase of Rs 2,499 was made for a friend on card XX9012.",
            )
        bodies.forEachIndexed { case, body ->
            assertEquals(MoneyDirection.DEBIT to true, moved(body), "case $case")
        }
    }
}
