// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** derived.db is found damaged in the middle of an act: the decision is saved all the same. */
class DecisionsOverDamageTest {
    @get:Rule val world = KeeperWorld()

    private suspend fun everyAct(atLast: Boolean) {
        val inbox = Inbox(world)
        inbox.fill()
        val saved = world.save()
        DECISION_CASES.forEach { case ->
            var later = 1
            if (atLast) {
                // A run with nothing wrong tells how many statements the act asks of derived.db.
                world.restore(saved)
                case.arrange(inbox)
                val dry = case.prepare(inbox)
                val before = world.faults.stepsOf(DERIVED)
                dry()
                later = world.faults.stepsOf(DERIVED) - before
            }
            world.restore(saved)
            case.arrange(inbox)
            val act = case.prepare(inbox)
            world.faults.damage(DERIVED, later)
            assertEquals(case.name, DecisionOutcome.DONE, act())
            named(case.name) { assertFalse("damage was met", world.faults.isWaiting(DERIVED)) }
            world.faults.free(DERIVED)
            world.rebuild()
            named(case.name) { case.kept(inbox) }
        }
    }

    @Test
    fun everyActIsSavedWhenDerivedDataIsDamagedAtItsFirstQuery() = runBlocking { everyAct(atLast = false) }

    @Test
    fun everyActIsSavedWhenDerivedDataIsDamagedAtItsLastQuery() = runBlocking { everyAct(atLast = true) }
}
