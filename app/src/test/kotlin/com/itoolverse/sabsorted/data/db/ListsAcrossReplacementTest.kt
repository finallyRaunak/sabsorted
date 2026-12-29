// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import app.cash.turbine.test
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.Origin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

private const val QUIET_MS = 200L

/** What is collected by a screen goes on after a database was replaced. */
class ListsAcrossReplacementTest {
    @get:Rule val world = KeeperWorld()

    // Until nothing more comes, so that the next wait is for the next thing alone.
    private suspend fun Channel<Unit>.settle() {
        while (withTimeoutOrNull(QUIET_MS) { receive() } != null) {
            // More of the same change.
        }
    }

    private suspend fun Channel<Unit>.announced(what: String) =
        assertNotNull(what, withTimeoutOrNull(QUIET_MS * 10) { receive() })

    @Test
    fun changesAnnounceEveryWriteAlsoAfterDerivedDataWasReplaced() =
        runBlocking {
            world.message(1)
            world.message(2)
            assertEquals(ImportEnd.FINISHED, world.import.run())

            val changes = Channel<Unit>(Channel.UNLIMITED)
            val collecting = launch { world.lists.changes().collect { changes.send(it) } }
            with(changes) {
                settle()
                world.repo.moveToBin(listOf(world.handle(world.message(3))))
                world.writer.write(emptyList(), Origin.NEW)
                settle()

                world.keeper.derived { it.dao().updatePlacement(1, null, null, MessagePlace.BIN, "") }
                announced("a first write to the rows")
                settle()
                world.keeper.derived { it.dao().updatePlacement(1, null, null, MessagePlace.INBOX, "") }
                announced("a second write to the rows")
                settle()

                world.replace(DERIVED)
                settle()
                assertEquals(ImportEnd.FINISHED, world.import.run())
                announced("a write to the new derived.db")
                settle()

                assertEquals(DecisionOutcome.DONE, world.repo.setPinned(world.key(1), true).outcome)
                announced("a decision")
            }
            collecting.cancel()
        }

    @Test
    fun theRuleListsGoOnAfterUserDbWasReplaced() =
        runBlocking {
            world.repo.spamRules().test {
                assertEquals(0, awaitItem().size)
                world.repo.addWordRule(listOf("quartz"))
                assertEquals(1, awaitItem().size)

                world.replace(USER)

                assertEquals(0, awaitItem().size)
                world.repo.addWordRule(listOf("marble"))
                assertEquals(listOf("marble"), awaitItem().single().words)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
