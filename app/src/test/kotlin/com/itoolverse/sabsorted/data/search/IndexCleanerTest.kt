// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

private const val MARKED = "qzxwvjkremovedmarker"

// The index stores a word as what differs from the word before it, so the first letters may be left out.
private const val SOUGHT = "wvjkremovedmarker"

class IndexCleanerTest {
    private var failing: Throwable? = null

    // Fails the merge of the index, as a full disk or a busy file would.
    private val driver =
        object : SQLiteDriver {
            private val inner = GuardedDriver(BundledSQLiteDriver())

            override fun open(fileName: String): SQLiteConnection {
                val connection = inner.open(fileName)
                return object : SQLiteConnection by connection {
                    override fun prepare(sql: String): SQLiteStatement {
                        if ("'optimize'" in sql) failing?.let { throw it }
                        return connection.prepare(sql)
                    }
                }
            }
        }

    @get:Rule val databases = TestDatabases { driver }

    private val dao get() = databases.derived.dao()

    private val open = OpenDatabases({ databases.user }, { databases.derived })

    private fun cleaner() = IndexCleaner(open)

    private fun holds(file: File) = file.exists() && SOUGHT in file.readText(Charsets.ISO_8859_1)

    private fun log() = File(databases.derivedFile.path + "-wal")

    private suspend fun removeMarkedRows() {
        val rows = (1L..200L).map { dao.insertRow(messageRow(it)) }
        dao.putSearch(rows.map { SearchRow(it, "made up $it" + if (it % 20 == 0L) " $MARKED" else "", "sender", "") })
        assertTrue("the word is on disk before", holds(databases.derivedFile) || holds(log()))
        dao.deleteRows(rows.filter { it % 20 == 0L })
        dao.putState(SyncKey.INDEX_CLEANUP_DUE, "1")
    }

    @Test
    fun aRemovedWordIsInNoByteOfTheDatabaseOrItsLogAfterAClean() =
        runBlocking {
            removeMarkedRows()

            assertTrue(cleaner().run())

            assertEquals("database", false, holds(databases.derivedFile))
            assertEquals("log", false, holds(log()))
            assertNull(dao.state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun theCleanStaysDueWhileAReaderHoldsTheLogUp() =
        runBlocking {
            removeMarkedRows()
            val reader = BundledSQLiteDriver().open(databases.derivedFile.path)
            reader.execSQL("BEGIN")
            reader.prepare("SELECT COUNT(*) FROM message").use { it.step() }
            dao.putState(SyncKey.HIGHEST_SMS_ID, "200")

            assertEquals(false, cleaner().run())
            assertNotNull(dao.state(SyncKey.INDEX_CLEANUP_DUE))

            reader.execSQL("COMMIT")
            reader.close()
            assertTrue(cleaner().run())
            assertNull(dao.state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun anErrorOfSqliteLeavesTheCleanDueAndIsNotThrown() =
        runBlocking {
            removeMarkedRows()
            failing = SQLiteException("made up: database or disk is full")

            assertEquals(false, cleaner().run())

            failing = null
            assertNotNull(dao.state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun cancellationIsPassedOn() {
        runBlocking { removeMarkedRows() }
        failing = CancellationException("made up")

        assertThrows(CancellationException::class.java) { runBlocking { cleaner().run() } }
    }

    @Test
    fun aDatabaseThatIsNotThereLeavesTheCleanForLater() =
        runBlocking {
            open.derivedThere = false
            assertEquals(false, cleaner().run())
        }
}
