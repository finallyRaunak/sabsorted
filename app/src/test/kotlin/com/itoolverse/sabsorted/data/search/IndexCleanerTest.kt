// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

private const val MARKED = "qzxwvjkremovedmarker"

// The index stores a word as what differs from the word before it, so the first letters may be left out.
private const val SOUGHT = "wvjkremovedmarker"

class IndexCleanerTest {
    @get:Rule val databases = TestDatabases()

    private val dao get() = databases.derived.dao()

    private fun cleaner() = IndexCleaner { work -> work(databases.derived) }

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
    fun aDatabaseThatIsNotThereLeavesTheCleanForLater() =
        runBlocking {
            assertEquals(false, IndexCleaner { null }.run())
        }
}
