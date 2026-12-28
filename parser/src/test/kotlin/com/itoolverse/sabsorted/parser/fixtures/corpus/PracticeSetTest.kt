// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import org.junit.jupiter.api.Assertions.assertEquals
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
}
