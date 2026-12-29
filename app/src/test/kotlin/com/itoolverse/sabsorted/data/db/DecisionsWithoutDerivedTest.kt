// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A decision is saved while the sorted index is gone, and holds once the index is back. */
class DecisionsWithoutDerivedTest {
    @get:Rule val world = KeeperWorld()

    private suspend fun everyAct(
        takeAway: suspend () -> Unit,
        giveBack: () -> Unit = {},
    ) {
        val inbox = Inbox(world)
        inbox.fill()
        val saved = world.save()
        DECISION_CASES.forEach { case ->
            world.restore(saved)
            case.arrange(inbox)
            takeAway()
            val act = case.prepare(inbox)
            assertEquals(case.name, DecisionOutcome.DONE, act())
            giveBack()
            world.rebuild()
            named(case.name) { case.kept(inbox) }
        }
    }

    @Test
    fun everyActIsSavedWhileDerivedDataIsMissing() =
        runBlocking {
            everyAct(takeAway = { world.loseDerived() })
        }

    @Test
    fun everyActIsSavedWhileDerivedDataCannotBeOpened() =
        runBlocking {
            everyAct(
                takeAway = { world.faults.hold(DERIVED) },
                giveBack = { world.faults.free(DERIVED) },
            )
        }
}

/** A failure says which act it is of. */
internal inline fun named(
    name: String,
    check: () -> Unit,
) {
    try {
        check()
    } catch (e: AssertionError) {
        throw AssertionError("$name: ${e.message}", e)
    } catch (e: IllegalStateException) {
        throw AssertionError("$name: ${e.message}", e)
    }
}
