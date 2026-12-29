// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class LargeImportEvenDeathTest {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a death at each even transaction boundary of a 1,203 message import loses and doubles nothing`() =
        runBlocking<Unit> { dieAtEverySecondBoundary(world, first = 1) }
}
