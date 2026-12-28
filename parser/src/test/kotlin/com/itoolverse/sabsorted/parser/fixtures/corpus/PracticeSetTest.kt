// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PracticeSetTest {
    private val messages = PracticeSet.all

    @Test
    fun `every message is well formed and made up`() {
        assertEquals(emptyList<String>(), contentProblems("practice", messages, MadeUpBrands.list))
    }

    @Test
    fun `every category, language and sender form is covered`() {
        assertEquals(emptyList<String>(), coverageProblems(messages, perCell = 4))
    }

    @Test
    fun `every hard case is present`() {
        assertEquals(emptyList<String>(), missingCases(messages, MadeUpBrands.list))
    }

    @Test
    fun `eight banks each send every kind of alert`() {
        assertEquals(emptyList<String>(), bankProblems(messages, MadeUpBrands.list, minBanks = 8))
    }

    @Test
    fun `a refund still on its way is not a finished one`() {
        val body = "Refund started: Rs 10 will be credited to your account."

        assertTrue("missing: refund finished" in missingIn(ExpectedCategory.ORDERS, "DemoShop", body))
    }

    @Test
    fun `any amount from a stranger is not a price quote`() {
        val missing = missingIn(ExpectedCategory.PEOPLE, phoneSender(n = 1), "I sent you Rs 10.", paise("10"))

        assertTrue("missing: price quoted by an unsaved number" in missing)
    }

    @Test
    fun `any link from a stranger is not a meeting link`() {
        val missing = missingIn(ExpectedCategory.PEOPLE, phoneSender(n = 1), "Photos: https://pics.example/a")

        assertTrue("missing: meeting link from an unsaved number" in missing)
    }

    @Test
    fun `a delivery from a phone number is not a ticket`() {
        val body = "Your parcel is out for delivery today."
        val missing = missingIn(ExpectedCategory.ORDERS, phoneSender(n = 1), body)

        assertTrue("missing: ticket from a phone number" in missing)
    }

    @Test
    fun `a code may be written in two halves or in Devanagari digits`() {
        listOf("482 915", "482-915", "482915", "४८२ ९१५").forEach { written ->
            assertEquals(emptyList<String>(), codeFaults("Your code is $written.", code = "482915"), written)
        }
    }

    @Test
    fun `part of a longer number is not the expected code`() {
        val longer = listOf("4829157", "1482915", "482 9157", "48 2915", "AB482915")
        val joined = listOf("482915-1573", "482915.50", "1,482915")

        (longer + joined).forEach { written ->
            assertEquals(1, codeFaults("Your code is $written.", code = "482915").size, written)
        }
    }

    @Test
    fun `the cases that depend on the person are present`() {
        assertEquals(emptyList<String>(), missingScenarios(messages))
    }

    @Test
    fun `a bank of the other set does not count as a further one`() {
        val same = bankProblems(messages, MadeUpBrands.list, minBanks = 1, alreadyCovered = messages)

        assertTrue("0 further banks send every alert, needs 1" in same)
    }

    @Test
    fun `a saved contact is never expected in spam`() {
        val draft =
            family("only", Language.ENGLISH, phoneSender(n = 1)) {
                message(1, ExpectedCategory.PEOPLE, "Hello", Expected(mayBeSpam = true), contact = Contact.SAVED)
            }
        val problems = contentProblems("practice", numbered("practice", draft), MadeUpBrands.list)

        assertEquals(listOf("practice-people-001: may be spam, but must not be"), problems)
    }

    private fun codeFaults(
        body: String,
        code: String,
    ): List<String> {
        val drafts =
            family("only", Language.ENGLISH, "DemoShop") {
                message(1, ExpectedCategory.OTP, body, Expected(codes = listOf(code)))
            }
        return contentProblems("practice", numbered("practice", drafts), MadeUpBrands.list)
            .filter { "expected code" in it }
    }

    /** The hard cases missing from a set that holds only this message. */
    private fun missingIn(
        category: ExpectedCategory,
        sender: String,
        body: String,
        amountPaise: Long? = null,
    ): List<String> {
        val drafts =
            family("only", Language.ENGLISH, sender) {
                message(1, category, body, Expected(amountPaise = amountPaise))
            }
        return missingCases(numbered("practice", drafts), MadeUpBrands.list)
    }
}
