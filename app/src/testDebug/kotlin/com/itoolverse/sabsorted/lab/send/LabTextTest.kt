// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabTextTest {
    // Close to Android's own counting: shorter parts for text outside the 7-bit alphabet.
    private fun count(text: String): Int {
        val wide = text.any { it.code > 127 }
        val one = if (wide) 70 else 160
        val each = if (wide) 67 else 153
        return if (text.length <= one) 1 else (text.length + each - 1) / each
    }

    private fun isHindi(text: String) = text.any { it in '\u0900'..'\u097F' }

    @Test
    fun `a made-up text is in the asked script and takes the asked number of parts`() {
        for (hindi in listOf(false, true)) {
            for (parts in listOf(1, 3)) {
                val text = labText(hindi, parts, ::count)

                assertEquals("hindi $hindi, parts $parts", parts, count(text))
                assertEquals(hindi, isHindi(text))
                assertTrue(text.isNotBlank())
            }
        }
    }

    @Test
    fun `an English text holds nothing outside ASCII`() {
        assertFalse(labText(false, 3, ::count).any { it.code > 127 })
    }
}
