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
import org.junit.jupiter.api.Test

// Sentences as test names, as in the other test sets.
@Suppress("FunctionNaming")
class HeldOutSetTest {
    private val messages = HeldOutSet.all

    @Test
    fun `every message is well formed and made up`() {
        assertEquals(emptyList<String>(), contentProblems("heldout", messages))
    }

    @Test
    fun `every category, language and sender form is covered`() {
        assertEquals(emptyList<String>(), coverageProblems(messages, perCell = 3))
    }

    @Test
    fun `every hard case is present`() {
        assertEquals(emptyList<String>(), missingCases(messages))
    }

    @Test
    fun `four further banks each have a full family`() {
        assertEquals(emptyList<String>(), bankProblems(messages, minBanks = 4, perBank = 9))
    }

    @Test
    fun `no wording is shared with the practice set`() {
        assertEquals(emptyList<String>(), overlapProblems(PracticeSet.all, messages))
    }
}
