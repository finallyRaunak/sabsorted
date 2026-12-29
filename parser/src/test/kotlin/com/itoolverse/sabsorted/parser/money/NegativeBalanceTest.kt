// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A balance below zero is never shown as money held (RULE-35). A dash that only separates is no sign. */
class NegativeBalanceTest {
    private fun assertMoney(
        expected: String,
        vararg bodies: String,
    ) {
        val wrong =
            bodies.indices.filter {
                val money = sorted(SERVICE, bodies[it]).money
                "${money.balancePaise} ${money.amountPaise}" != expected
            }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a negative balance is not shown, nor taken for the amount`() =
        assertMoney(
            "null null",
            "Available balance: -₹500.",
            "Available balance: −₹500.",
            "Available balance: –Rs 500.",
            "Available balance: - INR 500.00",
            "Available balance is - INR 500.00.",
            "Available balance = - Rs 500",
            "Available balance Rs -500",
            "Available balance: INR - 500",
            "Available balance −Rs 500",
            "Avl Bal -Rs 500",
            "Balance -Rs 500",
            "Bal−Rs 500",
            "Available balance− Rs 500",
            "Avl balance is- INR 25.00",
            "Available balance: (-) Rs 500",
            "Available balance (-)Rs 500",
            "Available balance: Rs (-) 500",
            "Available balance: (Rs 500.00)",
            "Available balance ₹ (500)",
            "आपका बैलेंस −₹500 है।",
            "खाते में शेष: - रु 500",
            "Aapka balance -Rs 500 hai",
            "Balance hai - Rs 500",
        )

    @Test
    fun `the debit beside a negative balance is kept`() =
        assertMoney(
            "null 50000",
            "Your account was debited by INR 500.00. Available balance is - INR 25.00.",
            "Your account was debited by INR 500.00. Available balance: −₹25.",
        )

    @Test
    fun `a dash that separates a label from its figure is no sign`() =
        assertMoney(
            "50000 null",
            "Avl Bal - Rs 500",
            "Avl Bal – Rs 500",
            "Available Balance — INR 500.00",
            "A/c XX4821 balance - ₹500 as on 29 Dec",
            "शेष - रु 500",
            "Aapka balance - Rs 500 hai",
            "Balance: Rs 500",
            "Balance is Rs 500/-",
            "Avl Bal Rs 500 - call 1800 000 0000",
        )

    @Test
    fun `zero and a figure after a range stay as they were`() =
        assertMoney(
            "0 null",
            "Available balance: Rs 0.00",
            "Avl Bal - Rs 0",
        )

    @Test
    fun `a dash glued to a colon is punctuation`() =
        assertMoney(
            "50000 null",
            "Avl Bal:- Rs 500",
            "Bal:-Rs.500",
            "Balance :- INR 500",
            "Avl Bal:– Rs 500",
            "Balance:-₹500",
            "शेष:- रु 500",
            "Aapka balance:- Rs 500 hai",
            "Your balance is:- Rs 500",
        )

    @Test
    fun `a dash set off from the colon and set against the figure is a minus`() =
        assertMoney(
            "null null",
            "Balance: -Rs 500",
            "Balance: −₹500",
            "Balance : –INR 500",
            "Avl Bal:- -Rs 500",
            "Balance:(-) Rs 500",
        )

    @Test
    fun `a dash glued to its label only separates`() =
        assertMoney(
            "50000 null",
            "Avl Bal- Rs 500",
            "Bal-Rs 500",
            "Balance- INR 500",
            "Avl Bal– Rs 500",
            "Bal.-Rs.500",
            "Balance-₹500",
            "शेष- रु 500",
        )

    private fun limit(body: String) = sorted(SERVICE, body).money.availableLimitPaise

    @Test
    fun `a limit below zero is not shown`() {
        val bodies =
            listOf(
                "Available limit: -Rs 500",
                "Available limit: −₹500",
                "Avl Lmt -Rs 500",
                "Available limit is - INR 500",
                "Available limit: (Rs 500)",
                "उपलब्ध सीमा: -रु 500",
            )
        val wrong = bodies.indices.filter { limit(bodies[it]) != null }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a limit after a separator or a glued dash is read`() {
        val bodies =
            listOf(
                "Avl Lmt:- Rs 500",
                "Available limit:-Rs.500",
                "Available limit :– INR 500",
                "Available limit - Rs 500",
                "Available limit: Rs 500",
                "Available limit- Rs 500",
                "Avl Lmt-Rs 500",
                "उपलब्ध सीमा:- रु 500",
            )
        val wrong = bodies.indices.filter { limit(bodies[it]) != 50_000L }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }
}
