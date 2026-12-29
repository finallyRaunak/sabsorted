// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A transaction whose end and rollback both fail. Room would keep the connection for ever.

package com.itoolverse.sabsorted.data.db

import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.note
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.TimeUnit

class StuckRollbackTest {
    @get:Rule val app = KeeperFixture()

    @get:Rule val timeout = Timeout(8, TimeUnit.SECONDS)

    private var failing = false

    private fun keeper() =
        app.start(
            driver =
                HookedDriver(
                    onStep = {
                        if (failing && (it == "END TRANSACTION" || it == "ROLLBACK TRANSACTION")) {
                            throw sqliteError(10)
                        }
                    },
                ),
        )

    @Test
    fun theDecisionsAreOpenedAgainAndNothingIsMovedOrKept() =
        runBlocking {
            app.fill()
            val keeper = keeper()
            keeper.user { it.dao().info() }
            failing = true

            assertNull(keeper.user { it.dao().insertNote(note(providerId = 9)) })
            failing = false

            val kept = withTimeout(2_000) { keeper.user { it.dao().notesChangedAt(1, 0, 10).size } }
            assertEquals("the failed write was rolled back", 1, kept)
            withTimeout(2_000) { keeper.user { it.dao().insertNote(note(providerId = 9)) } }
            keeper.close()
            assertEquals(emptyList<Any>(), app.setAside())
        }

    @Test
    fun derivedDataIsOpenedAgainAndNotRemade() =
        runBlocking {
            app.fill()
            val keeper = keeper()
            keeper.derived { it.dao().putState(SyncKey.IMPORT_TOTAL, "kept") }
            failing = true

            assertNull(keeper.derived { it.dao().deleteRows(listOf(1L)) })
            failing = false

            val kept = withTimeout(2_000) { keeper.derived { it.dao().state(SyncKey.IMPORT_TOTAL) } }
            assertEquals("kept", kept)
            withTimeout(2_000) { keeper.derived { it.dao().putState(SyncKey.IMPORT_TOTAL, "written") } }
            assertEquals("written", keeper.derived { it.dao().state(SyncKey.IMPORT_TOTAL) })
            keeper.close()
        }

    @Test
    fun theFirstFileCanBeMadeAfterATransactionThatWouldNotEnd() =
        runBlocking {
            val keeper = keeper()
            failing = true

            assertNull(keeper.user { it.dao().info() })
            failing = false

            assertNotNull(withTimeout(2_000) { keeper.user { it.dao().info() } })
            assertEquals(emptyList<Any>(), app.setAside())
        }

    /** A rollback that fails after work that gave up by itself, with nothing wrong at `END`. */
    @Test
    fun aRollbackThatFailsOnItsOwnDoesNotLoseTheWriter() =
        runBlocking {
            app.fill()
            val keeper = keeper()
            keeper.derived { it.dao().count() }
            failing = true

            val answer =
                keeper.derived { database ->
                    database.useWriterConnection { connection ->
                        connection.immediateTransaction<Unit> { error("made up") }
                    }
                }
            failing = false

            assertNull(answer)
            withTimeout(2_000) { keeper.derived { it.dao().putState(SyncKey.IMPORT_TOTAL, "written") } }
            keeper.close()
        }
}
