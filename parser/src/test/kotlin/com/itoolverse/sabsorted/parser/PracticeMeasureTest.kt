// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.fixtures.corpus.MadeUpBrands
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.fixtures.measure.measure
import com.itoolverse.sabsorted.parser.fixtures.measure.problemsAgainst
import com.itoolverse.sabsorted.parser.fixtures.measure.readBaseline
import com.itoolverse.sabsorted.parser.fixtures.measure.write
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// Failures hold counts, names of counts and message ids only.
class PracticeMeasureTest {
    @Test
    fun `sorting of the practice set is no worse than its baseline`() {
        val now = measure(PracticeSet.all, MadeUpBrands.list)
        val baseline = readBaseline(checkNotNull(javaClass.getResource("/practice-baseline.txt")).readText())
        now.write(baseline)

        assertEquals(emptyList<String>(), problemsAgainst(baseline, now))
    }
}
