// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Decisions are written in `user { }` with `derived { }` inside it, so that what happens to derived data does
// not turn a saved decision into no answer.

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.note
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val SOON_MS = 5_000L

class CallOrderTest {
    @get:Rule val app = KeeperFixture()

    private suspend fun UserDatabase.notes() = dao().notesChangedAt(1, 0, 100)

    @Test
    fun damagedDerivedDataMetInsideLeavesTheOuterAnswerAndTheDecision() =
        runBlocking {
            app.fill(notes = 0)
            app.start().derived { it.dao().putState(SyncKey.IMPORT_TOTAL, "kept") }
            app.finishImport()
            var damages = 1
            val driver =
                HookedDriver(onStep = { if ("FROM sync_state" in it && damages-- > 0) throw sqliteError(11) })
            val keeper = app.start(driver = driver)

            val answer =
                keeper.user { database ->
                    database.dao().insertNote(note(providerId = 5))
                    assertNull(keeper.derived { it.dao().state(SyncKey.IMPORT_TOTAL) })
                    "DONE"
                }

            assertEquals("DONE", answer)
            assertEquals(1, keeper.user { it.notes().size })
            assertNull(keeper.derived { it.dao().state(SyncKey.IMPORT_TOTAL) })
            assertEquals(0, keeper.derived { it.dao().count() })
            assertEquals(NOW, keeper.user { it.dao().info() }?.derivedLostAt)
            assertEquals(emptyList<Any>(), app.setAside())
        }

    /** Noting the loss calls `user { }` from inside the outer one. */
    @Test
    fun lostDerivedDataFoundInsideDoesNotMakeTheCallWaitForItself() =
        runBlocking {
            app.fill(notes = 0)
            app.start().derived { it.dao().count() }
            app.finishImport()
            app.derivedFile.writeText("made up ".repeat(1_000))
            val keeper = app.start()

            val answer =
                withTimeout(SOON_MS) {
                    keeper.user { database ->
                        database.dao().insertNote(note(providerId = 5))
                        keeper.derived { it.dao().count() }
                    }
                }

            assertEquals(0, answer)
            assertEquals(NOW, keeper.user { it.dao().info() }?.derivedLostAt)
        }

    @Test
    fun manyNestedCallsAndPlainOnesAtOnceAllEndOnLostDerivedData() =
        runBlocking(Dispatchers.Default) {
            app.fill()
            app.start().derived { it.dao().count() }
            app.finishImport()
            app.derivedFile.writeText("made up ".repeat(1_000))
            val keeper = app.start()

            val answers =
                withTimeout(SOON_MS) {
                    (1..40)
                        .map { n ->
                            async {
                                if (n % 2 == 0) {
                                    keeper.derived { it.dao().count() }
                                } else {
                                    keeper.user { keeper.derived { it.dao().count() } }
                                }
                            }
                        }.awaitAll()
                }

            answers.forEach { assertNotNull(it) }
        }
}
