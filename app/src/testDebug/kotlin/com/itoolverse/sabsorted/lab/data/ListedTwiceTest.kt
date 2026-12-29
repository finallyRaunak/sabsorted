// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ListedTwiceTest {
    @Test
    fun `what one walk gives twice stays twice`() {
        assertEquals(listOf(1, 2, 2), joined(listOf(1, 2, 2), listOf(2, 1)) { it })
        assertEquals(listOf(1, 3, 3), joined(listOf(1), listOf(1, 3, 3)) { it })
        assertEquals(listOf(1, 2, 2), joined(listOf(1, 2), listOf(2, 1, 2)) { it })
    }

    @Test
    fun `what both walks give once is there once`() {
        assertEquals(listOf(1, 2, 3), joined(listOf(1, 2), listOf(2, 3, 1)) { it })
    }

    @Test
    fun `a chat that comes again is counted`() {
        assertEquals(0, listedTwice(listOf("a", "b")))
        assertEquals(2, listedTwice(listOf("a", "b", "a", "b")))
    }
}
