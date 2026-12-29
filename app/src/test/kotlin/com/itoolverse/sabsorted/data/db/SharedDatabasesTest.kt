// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Many callers at once.

package com.itoolverse.sabsorted.data.db

import androidx.room3.useReaderConnection
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.note
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

private const val CALLERS = 50

class SharedDatabasesTest {
    @get:Rule val app = KeeperFixture()

    @Test
    fun manyCallersAtOnceShareOneOpening() =
        runBlocking(Dispatchers.Default) {
            app.fill()
            val keeper = app.start()

            val opened = (1..CALLERS).map { async { keeper.user { it } } }.awaitAll()

            assertEquals(1, opened.distinct().size)
            assertNotNull(opened.first())
        }

    private fun damage() = app.userFile.overwrite(4096, app.userFile.length().toInt() - 4096)

    private suspend fun UserDatabase.read() = dao().notesChangedAt(1, 0, CALLERS * 10)

    @Test
    fun aDamagedDatabaseIsKeptOpenForThoseUsingItAndThenSetAsideOnce() =
        runBlocking {
            app.fill(notes = 200)
            val keeper = app.start()
            val held = CompletableDeferred<Unit>()
            val goOn = CompletableDeferred<Unit>()
            var lastUse: String? = null
            coroutineScope {
                launch {
                    keeper.user {
                        held.complete(Unit)
                        goOn.await()
                        lastUse = it.dao().info()?.generationId
                    }
                }
                held.await()
                damage()

                assertNull(keeper.user { it.read() })
                assertNull(keeper.user { "not run" })
                assertEquals(0, app.setAside().size)
                goOn.complete(Unit)
            }

            assertEquals("made-up-1", lastUse)
            assertEquals(1, app.setAside().size)
            assertNotEquals("made-up-1", keeper.user { it.dao().info() }?.generationId)
        }

    @Test
    fun aCallerThatIsCancelledStillLetsTheDamagedFileBeSetAside() =
        runBlocking {
            app.fill(notes = 200)
            val keeper = app.start()
            val held = CompletableDeferred<Unit>()
            val waiting = launch { keeper.user { held.complete(Unit).also { CompletableDeferred<Unit>().await() } } }
            held.await()
            damage()
            keeper.user { it.read() }

            waiting.cancelAndJoin()

            assertEquals(1, app.setAside().size)
        }

    @Test
    fun aCallWithinACallOnTheSameDatabaseDoesNotWaitForItself() =
        runBlocking {
            app.fill(notes = 200)
            val keeper = app.start()
            keeper.user { outer ->
                damage()
                assertNull(keeper.user { it.read() })
                assertNotNull(outer)
            }

            assertEquals(1, app.setAside().size)
        }

    /** Runs what was dispatched to it only when told to. */
    private class ByHand : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            queue.add(block)
        }

        fun runOne(): Boolean = queue.poll()?.also { it.run() } != null
    }

    private fun CoroutineScope.pumped(
        caller: ByHand,
        io: ByHand,
        work: suspend () -> Unit,
    ) {
        finish(launch(caller) { work() }, caller, io)
    }

    private fun finish(
        job: Job,
        caller: ByHand,
        io: ByHand,
    ) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!job.isCompleted) {
            check(System.nanoTime() < deadline) { "the call waits without end" }
            if (!caller.runOne() && !io.runOne()) Thread.sleep(1)
        }
    }

    @Test
    fun aCallerCancelledOnItsWayInIsNotCountedAsUsingTheDatabase() =
        runBlocking {
            app.fill(notes = 200)
            val caller = ByHand()
            val io = ByHand()
            val keeper = app.start(io = io)
            pumped(caller, io) { keeper.user { } }

            val cancelled = launch(caller) { keeper.user { "not run" } }
            caller.runOne()
            io.runOne()
            cancelled.cancel()
            finish(cancelled, caller, io)
            damage()
            pumped(caller, io) { assertNull(keeper.user { it.read() }) }

            assertEquals(1, app.setAside().size)
        }

    @Test
    fun workThatEndsAfterDamageWasMetIsAnsweredWithNothing() =
        runBlocking {
            app.fill()
            var damaged = false
            val failOnce = HookedDriver(onStep = { if (damaged && "made_up" in it) throw sqliteError(11) })
            val keeper = app.start(driver = failOnce)
            val wrote = CompletableDeferred<Unit>()
            val goOn = CompletableDeferred<Unit>()
            val writer =
                async {
                    keeper.user {
                        it.dao().insertNote(note(providerId = 77))
                        wrote.complete(Unit)
                        goOn.await()
                        "DONE"
                    }
                }
            wrote.await()
            damaged = true
            assertNull(keeper.user { it.run("SELECT 1 AS made_up") })
            goOn.complete(Unit)

            assertNull(writer.await())
            assertEquals(1, app.setAside().size)
            assertEquals(0, keeper.user { it.read().size })
        }

    /** Real damage in derived data, met by work nested in work on the decisions. */
    @Test
    fun realDamageInNestedDerivedDataLeavesTheDecisions() =
        runBlocking {
            app.fill()
            val keeper = app.start()

            val answer =
                keeper.user { outer ->
                    keeper.derived { it.dao().count() }
                    app.derivedFile.overwrite(0, 100)
                    app.derivedFile.resolveSibling("derived.db-wal").delete()
                    keeper.derived { database -> SyncKey.entries.map { database.dao().state(it) } }
                    outer.dao().info()?.generationId
                }

            assertEquals("made-up-1", answer)
            assertEquals(emptyList<Any>(), app.setAside())
        }

    private suspend fun UserDatabase.run(sql: String) =
        useReaderConnection { connection -> connection.usePrepared(sql) { it.step() } }

    /** Work on both at once must not put one database's damage on the other. */
    @Test
    fun damageInDerivedDataNeverMovesTheDecisions() =
        runBlocking {
            app.fill()
            val keeper = app.start()

            keeper.derived { _ ->
                assertThrows(androidx.sqlite.SQLiteException::class.java) {
                    runBlocking {
                        keeper.user {
                            throw androidx.sqlite.SQLiteException(
                                "Error code: 11, message: made up",
                            )
                        }
                    }
                }
            }

            assertEquals(0, app.setAside().size)
            assertEquals("made-up-1", keeper.user { it.dao().info() }?.generationId)
        }

    @Test
    fun anErrorOfTheWorkItselfReachesTheCaller() {
        val keeper = app.start()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { keeper.user { require(false) } }
        }
    }
}
