// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataProbesTest {
    private fun probe(name: String) = PROBES.single { it.name == name }

    @Test
    fun `query and text are written in different forms, both ways`() {
        listOf("hindiDigits", "asciiDigits", "plainAmount", "commaAmount").forEach {
            assertFalse(it, probe(it).query in probe(it).target)
        }
        assertTrue("1,240.00" in probe("plainAmount").target)
        assertTrue("7310" in probe("commaAmount").target)
    }
}
