// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A changed own number that is cut short at each step, then an act, then a start that hears something else.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull

/** What the phone tells at the next start. */
internal enum class Later { NOTHING, THROWS, ANOTHER, SAME }

internal class Interrupted(
    private val world: SyncWorld,
) {
    private val group = Group(world)

    /** [arm] sets up the fault for a step; it says whether the fault was met. */
    suspend fun atEveryStep(
        stepsAtLeast: Int,
        arm: (step: Int) -> () -> Boolean,
    ) {
        group.fill()
        world.keep("before")
        var step = 1
        var wasMet = true
        while (wasMet) {
            for (later in Later.entries) {
                wasMet = runOne(step, later, arm)
                if (!wasMet) break
            }
            step++
        }
        check(step > stepsAtLeast) { "too few steps: $step" }
    }

    private suspend fun runOne(
        step: Int,
        later: Later,
        arm: (Int) -> () -> Boolean,
    ): Boolean {
        val case = "step $step, then $later"
        world.back("before")
        world.phoneState.forgetOwnNumbers()
        world.reported = OWN_NUMBERS
        world.onAskedForNumbers = {}
        val met = arm(step)
        // Also a cancel ends here, as it does for the caller of a start.
        runCatching { world.ownNumbers.run() }
        val wasMet = met()
        world.disarm()
        world.restart()
        val began = world.ownNumbersKnown().isNotEmpty()

        // Another writer may come first, and the person acts on what is shown.
        world.catchUp.run()
        assertSafe("$case, before the act")
        val acted = world.decisions.setStarred(world.handle(group.binned), true)
        assertEquals(case, DecisionOutcome.DONE, acted.outcome)
        assertSafe("$case, after the act")

        hear(later)
        val result = world.startup.run()

        assertEquals(case, emptySet<StartStep>(), result.failed)
        assertSafe("$case, after the start")
        assertEquals(case, false, world.unfinished())
        if (began && later == Later.SAME) assertEquals(case, OWN_NUMBERS, world.ownNumbersKnown())
        assertNotNull(case, world.noteAt(group.binned.ref)?.starredAt)
        return wasMet
    }

    private fun hear(later: Later) {
        world.reported =
            when (later) {
                Later.NOTHING, Later.THROWS -> null
                Later.ANOTHER -> mapOf(1 to phoneSender(8))
                Later.SAME -> OWN_NUMBERS
            }
        world.onAskedForNumbers = { check(later != Later.THROWS) { "made-up failure" } }
    }

    /** No note without its message, nothing binned showing, and pins and mutes on the chat that shows. */
    private suspend fun assertSafe(case: String) {
        assertEquals(case, emptyList<Long>(), world.allNotes().filter { it.providerId == null }.map { it.id })
        assertEquals(case, MessagePlace.BIN, world.rowOf(group.binned.ref).placement)
        assertNotNull(case, world.noteAt(group.binned.ref)?.binAt)
        assertNotNull(case, world.noteAt(group.starred.ref)?.starredAt)
        if (!world.unfinished()) {
            val shown = world.rowOf(group.plain.ref).chatKey
            assertNotNull(case, group.chat(shown)?.pinnedAt)
            assertNotNull(case, group.chat(shown)?.mutedAt)
        }
        listOf(group.before, group.after)
            .mapNotNull { group.chat(it)?.pinnedAt }
            .firstOrNull()
            .let { assertNotNull(case, it) }
    }
}
