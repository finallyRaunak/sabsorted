// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.fixtures.measure.measure
import com.itoolverse.sabsorted.parser.fixtures.measure.problemsAgainst
import com.itoolverse.sabsorted.parser.fixtures.measure.readBaseline
import com.itoolverse.sabsorted.parser.fixtures.measure.write
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

// Failures and the report hold counts and names of counts only: never an id or anything from a message.
class HeldOutMeasureTest {
    @Test
    fun `sorting of the held-out set is no worse than its baseline`() {
        // The text of an exception could quote a message, so only its type is passed on.
        val now =
            runCatching { measure(HeldOutSet.all, heldOutBrands, showIds = false, writtenAgainst = false) }
                .getOrElse { throw AssertionError("measuring stopped with ${it.javaClass.name}") }
        val baseline = javaClass.getResource("/heldout-baseline.txt")?.let { readBaseline(it.readText()) }
        now.write(baseline)

        assertEquals(emptyList<String>(), problemsAgainst(baseline, now))
        assertNotNull(baseline, "there is no baseline to compare with")
    }
}
