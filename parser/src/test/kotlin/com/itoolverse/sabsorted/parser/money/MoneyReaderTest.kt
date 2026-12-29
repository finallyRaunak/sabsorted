// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDetails
import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.datesIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

internal fun money(body: String): MoneyDetails {
    val text = MessageText.of(body)
    val dates = datesIn(text, LocalDate.of(2026, 11, 20))
    val movement = findMovement(text, SenderKind.BUSINESS_HEADER)
    return readMoney(text, movement, findBill(text, SenderKind.BUSINESS_HEADER, dates))
}

class MoneyReaderTest {
    @Test
    fun `a movement gives its amount and direction`() {
        val read = money("Bal Rs 900. Rs 500 debited from a/c XX4821")
        assertEquals(50000, read.amountPaise)
        assertEquals(MoneyDirection.DEBIT, read.direction)
        assertEquals(90000, read.balancePaise)
    }

    @Test
    fun `a bill gives its amount and no direction`() {
        val read = money("Card XX4821: total due Rs 800, minimum due Rs 40, pay by 22-11-26")
        assertEquals(80000, read.amountPaise)
        assertNull(read.direction)
    }

    @Test
    fun `with no movement and no bill the first amount stated is the amount`() {
        assertEquals(41200, money("a/c XX4821 balance is Rs 412, below the Rs 1,000 minimum").amountPaise)
        assertEquals(12000, money("Flat Rs 120 off above Rs 399").amountPaise)
        assertNull(money("Your parcel is on the way").amountPaise)
    }

    @Test
    fun `a limit is read when stated and is null when absent`() {
        val read = money("Rs 500 spent on card XX4821. Avl limit Rs 46,701")
        assertEquals(4670100, read.availableLimitPaise)
        assertNull(read.balancePaise)
        assertNull(money("Rs 500 spent on card XX4821").availableLimitPaise)
    }

    @Test
    fun `a limit is read after each of its labels`() {
        val labels =
            listOf("Available credit limit Rs", "Limit available: Rs", "Available limit on card XX4821 is Rs")
        labels.forEachIndexed { case, label ->
            val read = money("Rs 500 spent on card XX4821. $label 900")
            assertEquals(90000, read.availableLimitPaise, "case $case")
            assertEquals(50000, read.amountPaise, "case $case")
        }
    }

    @Test
    fun `a balance of zero is zero and a balance not stated is null`() {
        assertEquals(0, money("Rs 500 debited from a/c XX4821. Avl Bal Rs 0.00").balancePaise)
        assertNull(money("Rs 500 debited from a/c XX4821").balancePaise)
    }

    @Test
    fun `a required, owed or negative balance is not the balance of the account`() {
        val bodies =
            listOf(
                "Keep a minimum balance of Rs 5,000 in a/c XX4821",
                "Please maintain a balance of Rs 5,000 in a/c XX4821",
                "Outstanding balance Rs 5,000 on card XX4821",
                "a/c XX4821 Bal -Rs 500",
                "a/c XX4821 Bal Rs 500 Dr",
            )
        bodies.forEachIndexed { case, body -> assertNull(money(body).balancePaise, "case $case") }
    }

    @Test
    fun `a due amount before the balance does not hide it`() {
        assertEquals(90000, money("Total due Rs 500, Bal Rs 900 in a/c XX4821").balancePaise)
    }

    @Test
    fun `the digits of the account or card are read`() {
        val bodies =
            listOf(
                "a/c XX4821 debited" to "4821",
                "account no. ending 7730 is debited" to "7730",
                "a/c *2095 debited" to "2095",
                "card **6604 used" to "6604",
                "AC 0032 DR" to "0032",
                "A/c 123456784821 debited" to "4821",
                "खाता XX५०४३ में" to "5043",
                "Rs 5 from XX1111 to your a/c XX2222" to "2222",
                "Rs 500 debited from a/c XX1111 to a/c XX2222" to "1111",
            )
        bodies.forEachIndexed { case, (body, digits) ->
            assertEquals(digits, money(body).accountDigits, "case $case")
        }
    }

    @Test
    fun `no digits or two accounts that cannot be told apart give null`() {
        assertNull(money("Rs 500 debited from your account").accountDigits)
        assertNull(money("Rs 500 debited. a/c XX1111, a/c XX2222").accountDigits)
        assertNull(money("Recharge done for mobile ending 4321").accountDigits)
    }
}
