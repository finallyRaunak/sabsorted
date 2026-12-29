// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.sync.ImportEnd
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val SOON_MS = 2_000L
private const val QUIET_MS = 200L

/** What the import says of itself goes on after derived.db was lost or replaced. */
class ProgressAcrossReplacementTest {
    @get:Rule val world = KeeperWorld()

    private suspend fun Channel<ImportProgress>.comesTo(wanted: ImportProgress) =
        assertNotNull(
            "never $wanted",
            withTimeoutOrNull(SOON_MS) {
                while (receive() != wanted) {
                    // What was said on the way.
                }
            },
        )

    private fun collected(check: suspend Channel<ImportProgress>.() -> Unit) =
        runBlocking {
            val said = Channel<ImportProgress>(Channel.UNLIMITED)
            val collecting = launch { world.import.progress.collect { said.send(it) } }
            said.check()
            collecting.cancel()
        }

    @Test
    fun aReplacedDerivedDbIsNotCalledFinished() {
        world.message(1)
        collected {
            assertEquals(ImportEnd.FINISHED, world.import.run())
            comesTo(ImportProgress.Finished)

            world.replace(DERIVED)

            comesTo(ImportProgress.NotStarted)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            comesTo(ImportProgress.Finished)
        }
    }

    @Test
    fun itSpeaksOnceDerivedDbCanBeReadAgain() {
        world.restart()
        world.faults.hold(DERIVED)
        collected {
            assertNull(withTimeoutOrNull(QUIET_MS) { receive() })

            world.faults.free(DERIVED)
            checkNotNull(world.keeper.derived { it.dao().count() })

            comesTo(ImportProgress.NotStarted)
        }
    }
}
