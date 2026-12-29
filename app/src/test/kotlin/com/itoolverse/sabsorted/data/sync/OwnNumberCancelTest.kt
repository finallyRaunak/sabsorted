// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

private const val STEPS_AT_LEAST = 2

class OwnNumberCancelTest {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a cancel at each question to the store leaves the next start to finish it`() =
        runBlocking<Unit> {
            Interrupted(world).atEveryStep(STEPS_AT_LEAST) { step ->
                var calls = 0
                world.store.onCall = { if (++calls == step) throw CancellationException("made-up cancel") }
                { calls >= step }
            }
        }

    @Test
    fun `a save that fails, at each save, leaves the next start to finish it`() =
        runBlocking<Unit> {
            Interrupted(world).atEveryStep(STEPS_AT_LEAST) { step ->
                val before = world.phoneState.saves
                world.phoneState.savesBeforeFailure = step - 1
                { world.phoneState.saves - before >= step }
            }
        }
}
