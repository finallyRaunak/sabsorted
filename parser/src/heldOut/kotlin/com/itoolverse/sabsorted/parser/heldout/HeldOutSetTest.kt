// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.fixtures.corpus.bankProblems
import com.itoolverse.sabsorted.parser.fixtures.corpus.contentProblems
import com.itoolverse.sabsorted.parser.fixtures.corpus.coverageProblems
import com.itoolverse.sabsorted.parser.fixtures.corpus.missingCases
import com.itoolverse.sabsorted.parser.fixtures.corpus.overlapProblems
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HeldOutSetTest {
    private val messages = HeldOutSet.all

    @Test
    fun `every message is well formed and made up`() {
        assertEquals(emptyList<String>(), contentProblems("heldout", messages, heldOutBrands))
    }

    @Test
    fun `every category, language and sender form is covered`() {
        assertEquals(emptyList<String>(), coverageProblems(messages, perCell = 3))
    }

    @Test
    fun `every hard case is present`() {
        assertEquals(emptyList<String>(), missingCases(messages, heldOutBrands))
    }

    @Test
    fun `four further banks each send every kind of alert`() {
        val problems = bankProblems(messages, heldOutBrands, minBanks = 4, alreadyCovered = PracticeSet.all)

        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun `no wording is shared with the practice set`() {
        assertEquals(emptyList<String>(), overlapProblems(PracticeSet.all, messages, heldOutBrands))
    }

    @Test
    fun `wording is the everyday kind`() {
        val bodies = messages.map { it.sms.body.lowercase() }
        val words = listOf("debited", "credited", "spent", "withdrawn", "refund", "delivered", "due", "कटे", "रिफंड")
        val codes = messages.filter { it.expected.codes.isNotEmpty() }
        val saysOtp = codes.count { Regex("otp|one time password|ओटीपी", RegexOption.IGNORE_CASE) in it.sms.body }

        assertEquals(emptyList<String>(), words.filter { word -> bodies.none { word in it } })
        assertTrue(2 * saysOtp > codes.size, "$saysOtp of ${codes.size} codes say OTP")
    }
}
