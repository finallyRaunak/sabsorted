// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Collecting a query for as long as the screen lives, while the database under it is replaced.

package com.itoolverse.sabsorted.data.db

import androidx.room3.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val SOON_MS = 3_000L
private const val BROKEN = "SELECT sender_key FROM sender_rule"
private const val PROBE = "SELECT COUNT(*) FROM db_info"

class ObservingTest {
    @get:Rule val app = KeeperFixture()

    /** While above 0, a statement starting with [broken] meets damage and the count goes down. */
    private var damages = 0
    private var broken = PROBE

    private fun keeper() =
        app.start(
            driver =
                HookedDriver(
                    onStep = {
                        if (damages > 0 && it.startsWith(broken)) {
                            damages--
                            throw sqliteError(11)
                        }
                    },
                ),
        )

    private fun CoroutineScope.watch(keeper: DatabaseKeeper): Pair<Channel<List<String>?>, kotlinx.coroutines.Job> {
        val seen = Channel<List<String>?>(Channel.UNLIMITED)
        val job =
            launch(Dispatchers.Default) {
                keeper.observeUser { it.dao().observeList(SenderList.BLOCKED) }.collect(seen::send)
            }
        return seen to job
    }

    private suspend fun Channel<List<String>?>.next() = withTimeout(SOON_MS) { receive() }

    private suspend fun DatabaseKeeper.block(key: String) =
        user { it.dao().upsertSenderRule(SenderRuleRow(key, SenderList.BLOCKED, 1, null, 1)) }

    /** Damage met by a caller that is not collecting. */
    private suspend fun DatabaseKeeper.meetDamage() {
        broken = PROBE
        damages = 1
        assertNull(user { it.probe() })
    }

    private suspend fun UserDatabase.probe() =
        useReaderConnection { connection ->
            connection.usePrepared(PROBE) { it.step() }
        }

    @Test
    fun valuesComeBeforeAndAfterAReplacement() =
        runBlocking {
            val keeper = keeper()
            keeper.block("made-up-old")
            val (seen, job) = watch(keeper)
            assertEquals(listOf("made-up-old"), seen.next())

            keeper.meetDamage()

            assertNull(seen.next())
            assertEquals(emptyList<String>(), seen.next())
            keeper.block("made-up-new")
            assertEquals(listOf("made-up-new"), seen.next())
            assertEquals(1, app.setAside().size)
            job.cancelAndJoin()
        }

    @Test
    fun twoCollectorsBothGoOn() =
        runBlocking {
            val keeper = keeper()
            val (first, firstJob) = watch(keeper)
            val (second, secondJob) = watch(keeper)
            assertEquals(emptyList<String>(), first.next())
            assertEquals(emptyList<String>(), second.next())

            keeper.meetDamage()
            listOf(first, second).forEach {
                assertNull(it.next())
                assertEquals(emptyList<String>(), it.next())
            }
            keeper.block("made-up")

            assertEquals(listOf("made-up"), first.next())
            assertEquals(listOf("made-up"), second.next())
            assertEquals(1, app.setAside().size)
            firstJob.cancelAndJoin()
            secondJob.cancelAndJoin()
        }

    @Test
    fun aCollectorCancelledAtAnyMomentFreesTheDatabase() =
        runBlocking {
            val keeper = keeper()
            keeper.block("made-up")
            for (wait in 0L..30L) {
                val (_, job) = watch(keeper)
                delay(wait % 7)
                job.cancelAndJoin()
            }

            keeper.meetDamage()

            assertEquals("a collector was left counted in", 1, app.setAside().size)
        }

    @Test
    fun damageMetByTheCollectorItselfIsReplaced() =
        runBlocking {
            app.fill()
            val keeper = keeper()
            broken = BROKEN
            damages = 1

            val (seen, job) = watch(keeper)

            assertNull(seen.next())
            assertEquals(emptyList<String>(), seen.next())
            assertEquals(1, app.setAside().size)
            job.cancelAndJoin()
        }

    @Test
    fun aQueryThatAlwaysMeetsDamageDoesNotMakeFilesWithoutEnd() =
        runBlocking {
            app.fill()
            val keeper = keeper()
            broken = BROKEN
            damages = Int.MAX_VALUE
            val (_, job) = watch(keeper)

            delay(700)
            job.cancelAndJoin()

            assertTrue("${app.setAside().size} folders", app.setAside().size in 1..2)
        }

    @Test
    fun aDatabaseThatCanBeOpenedLaterWakesItsCollector() =
        runBlocking {
            app.fill()
            setVersion(99)
            var opens = 0
            val keeper = app.start(driver = HookedDriver(onStep = { if (it == "PRAGMA user_version") opens++ }))
            val (seen, job) = watch(keeper)
            assertNull(seen.next())
            delay(300)
            val asked = opens
            delay(300)
            assertEquals("nothing is tried again by itself", asked, opens)

            setVersion(1)
            keeper.user { it.dao().info() }

            assertEquals(emptyList<String>(), seen.next())
            job.cancelAndJoin()
        }

    @Test
    fun derivedDataIsObservedAcrossARemake() =
        runBlocking {
            val keeper = keeper()
            val seen = Channel<Int?>(Channel.UNLIMITED)
            val job =
                launch(Dispatchers.Default) {
                    keeper
                        .observeDerived { database -> kotlinx.coroutines.flow.flow { emit(database.dao().count()) } }
                        .collect(seen::send)
                }
            assertEquals(0, withTimeout(SOON_MS) { seen.receive() })

            broken = "SELECT COUNT(*) FROM message"
            damages = 1
            assertNull(keeper.derived { it.dao().count() })

            assertNull(withTimeout(SOON_MS) { seen.receive() })
            assertEquals(0, withTimeout(SOON_MS) { seen.receive() })
            job.cancelAndJoin()
        }

    private fun setVersion(version: Int) {
        val connection = BundledSQLiteDriver().open(app.userFile.path)
        connection.execSQL("PRAGMA user_version = $version")
        connection.close()
    }
}
