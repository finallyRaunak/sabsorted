// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.room3.RoomDatabase
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.note
import com.itoolverse.sabsorted.data.user.DbInfoRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class DatabasesTest {
    @get:Rule val databases = TestDatabases()

    private suspend fun RoomDatabase.pragma(name: String): String =
        useReaderConnection { connection ->
            connection.usePrepared("PRAGMA $name") {
                it.step()
                it.getText(0)
            }
        }

    /** Asks two readers that are both held at once, and the writer. */
    private suspend fun RoomDatabase.onEveryConnection(name: String): List<String> =
        coroutineScope {
            val firstHeld = CompletableDeferred<Unit>()
            val secondHeld = CompletableDeferred<Unit>()

            suspend fun read(
                mine: CompletableDeferred<Unit>,
                other: CompletableDeferred<Unit>,
            ) = useReaderConnection { connection ->
                mine.complete(Unit)
                other.await()
                connection.usePrepared("PRAGMA $name") {
                    it.step()
                    it.getText(0)
                }
            }
            val first = async { read(firstHeld, secondHeld) }
            val second = async { read(secondHeld, firstHeld) }
            val readers = listOf(first.await(), second.await())
            readers +
                useWriterConnection { connection ->
                    connection.usePrepared("PRAGMA $name") {
                        it.step()
                        it.getText(0)
                    }
                }
        }

    private fun <T> onFile(
        path: String,
        work: (SQLiteConnection) -> T,
    ): T {
        val connection = BundledSQLiteDriver().open(path)
        return try {
            work(connection)
        } finally {
            connection.close()
        }
    }

    @Test
    fun theDecisionsAreWrittenThroughToTheDiskAtEveryCommit() =
        runBlocking {
            assertEquals("2", databases.user.pragma("synchronous"))
            assertEquals("truncate", databases.user.pragma("journal_mode"))
        }

    @Test
    fun derivedDataUsesAWriteAheadLog() =
        runBlocking {
            assertEquals("wal", databases.derived.pragma("journal_mode"))
        }

    @Test
    fun everyConnectionOfTheDerivedDatabaseOverwritesWhatIsRemoved() =
        runBlocking {
            assertEquals(listOf("1", "1", "1"), databases.derived.onEveryConnection("secure_delete"))
        }

    @Test
    fun theOneConnectionOfTheDecisionsOverwritesWhatIsRemoved() =
        runBlocking {
            assertEquals("1", databases.user.pragma("secure_delete"))
        }

    /** The bundled SQLite overwrites by itself, so the driver is tried over one that does not. */
    @Test
    fun everyConnectionTheDriverOpensOverwritesWhatIsRemoved() {
        val driver = GuardedDriver(forgetful)
        val path = databases.userFile.path
        val connections = listOf(driver.open(path), driver.open(path))

        val answers =
            connections.map { connection ->
                connection.prepare("PRAGMA secure_delete").use {
                    it.step()
                    it.getLong(0)
                }
            }
        connections.forEach { it.close() }

        assertEquals(listOf(1L, 1L), answers)
    }

    private val forgetful =
        object : SQLiteDriver {
            override fun open(fileName: String): SQLiteConnection =
                BundledSQLiteDriver().open(fileName).also { it.execSQL("PRAGMA secure_delete = 0") }
        }

    @Test
    fun aDecisionDatabaseOfANewerVersionIsRefusedAndLeftAsItWas() {
        runBlocking {
            openUser(databases.userFile.path).run {
                val info = DbInfoRow(generationId = "made-up", lastChange = 1, importedAt = null, derivedLostAt = null)
                dao().putInfo(info)
                dao().insertNote(note(providerId = 1))
                close()
            }
        }
        onFile(databases.userFile.path) { it.execSQL("PRAGMA user_version = 99") }
        val before = databases.userFile.readBytes()

        assertThrows(IllegalStateException::class.java) {
            runBlocking { databases.user.dao().info() }
        }
        databases.user.close()

        assertArrayEquals(before, databases.userFile.readBytes())
    }

    @Test
    fun derivedDataWithoutAMigrationIsNotDroppedByItself() {
        onFile(databases.derivedFile.path) {
            it.execSQL("CREATE TABLE kept (label TEXT)")
            it.execSQL("INSERT INTO kept VALUES ('made up')")
            it.execSQL("PRAGMA user_version = 99")
        }

        assertThrows(IllegalStateException::class.java) {
            runBlocking { databases.derived.dao().count() }
        }
        databases.derived.close()

        val left =
            onFile(databases.derivedFile.path) { connection ->
                connection.prepare("SELECT COUNT(*) FROM kept").use {
                    it.step()
                    it.getLong(0)
                }
            }
        assertEquals(1L, left)
    }
}
