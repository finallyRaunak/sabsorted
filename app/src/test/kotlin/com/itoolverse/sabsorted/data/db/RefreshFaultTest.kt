// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Room looks for changed tables in a coroutine of its own, which nothing waits for. It catches what SQLite
// throws there and nothing else, and what it does not catch ends the process.

package com.itoolverse.sabsorted.data.db

import androidx.room3.RoomDatabase
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.note
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout
import java.util.concurrent.TimeUnit

private const val STEPS_OF_A_REFRESH = 12
private const val IO_ERROR = 10
private const val FULL = 13

private fun inRefresh() = Thread.currentThread().name.contains("Room Invalidation")

class RefreshFaultTest {
    @get:Rule val app = KeeperFixture()

    @get:Rule val folder = TemporaryFolder()

    // A connection that Room never takes back leaves the next caller waiting without end.
    @get:Rule val timeout = Timeout(8, TimeUnit.SECONDS)

    // From the first runTest on, what no coroutine caught is kept and fails the next one.
    @Before
    fun collect() = runTest {}

    private fun assertNothingEscaped() = runTest {}

    private suspend fun refreshed(database: RoomDatabase) {
        database.invalidationTracker.refreshAsync()
        database
            .getCoroutineScope()
            .coroutineContext.job.children
            .toList()
            .joinAll()
    }

    @Test
    fun `a death of a test that meets the look for changes stays there`() {
        // The same case, again and again: the moment of the other thread varies.
        repeat(STEPS_OF_A_REFRESH + 1) {
            val driver = CrashingDriver()
            val database = openDerived(folder.newFolder().resolve("derived.db").path, driver)
            runBlocking {
                database.dao().count()
                driver.dieAt = 0
                refreshed(database)
            }
            database.close()
        }
        assertNothingEscaped()
    }

    @Test
    fun `a death of a mortal process that meets the look for changes stays there`() {
        for (step in 1..STEPS_OF_A_REFRESH) {
            app.clear()
            val steps = Steps()
            val keeper = app.start(mortal = steps)
            runBlocking {
                keeper.derived { database ->
                    database.dao().count()
                    refreshed(database)
                    steps.dieAt = steps.taken + step
                    refreshed(database)
                }
            }
        }
        assertNothingEscaped()
    }

    // Room asks this when it takes a connection back, also from a look for changes that nothing waits for.
    @Test
    fun `a connection of a process that ended says that it is in no transaction`() {
        val driver = MortalDriver(Steps())
        val connection = driver.open(folder.newFolder().resolve("made-up.db").path)
        connection.prepare("BEGIN").use { it.step() }
        assertTrue(connection.inTransaction())
        driver.drop()
        assertFalse(connection.inTransaction())
    }

    @Test
    fun `no error of the file in the look for changes leaves it`() {
        val statements = listOf("BEGIN", "SELECT * FROM room_table_modification_log", "END", "ROLLBACK")
        var failing = emptyList<String>()
        var code = IO_ERROR
        var met = 0
        val driver =
            HookedDriver(
                onStep = { sql ->
                    if (inRefresh() && failing.any { sql.startsWith(it) }) {
                        met++
                        throw sqliteError(code)
                    }
                },
            )
        val cases = statements.map { listOf(it) } + listOf(listOf("END", "ROLLBACK"), statements)
        for (error in listOf(IO_ERROR, FULL)) {
            for (case in cases) {
                app.clear()
                val keeper = app.start(driver = driver)
                runBlocking {
                    keeper.user { database ->
                        database.dao().info()
                        refreshed(database)
                        failing = case
                        code = error
                        refreshed(database)
                        refreshed(database)
                        failing = emptyList()
                    }
                    assertNotNull(keeper.user { it.dao().insertNote(note(providerId = 9)) })
                }
            }
        }
        check(met > cases.size) { "the faults were not met: $met" }
        assertNothingEscaped()
    }
}
