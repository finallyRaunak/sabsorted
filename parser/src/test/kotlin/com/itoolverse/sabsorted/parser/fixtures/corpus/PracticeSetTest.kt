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
