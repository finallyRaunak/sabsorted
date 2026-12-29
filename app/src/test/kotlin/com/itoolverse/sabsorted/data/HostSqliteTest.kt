// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Room and the bundled SQLite work in a plain unit test, on a file. */
class HostSqliteTest {
    @get:Rule val folder = TemporaryFolder()

    private fun open(): HostSampleDatabase =
        Room
            .databaseBuilder<HostSampleDatabase>(name = folder.root.resolve("sample.db").path)
            .setDriver(BundledSQLiteDriver())
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()

    @Test
    fun anErrorKeepsItsSqliteCode() {
        val file = folder.root.resolve("not-a-database.db").apply { writeText("made up ".repeat(1_000)) }
        val connection = BundledSQLiteDriver().open(file.path)

        val error =
            assertThrows(SQLiteException::class.java) { connection.prepare("SELECT * FROM sqlite_master").step() }

        assertTrue("code 26 expected", error.message.orEmpty().contains("26"))
        connection.close()
    }

    @Test
    fun aRowIsThereAfterTheDatabaseIsOpenedAgain() =
        runBlocking {
            open().run {
                sampleDao().insert(HostSampleRow(1, "made up"))
                close()
            }
            open().run {
                assertEquals(1, sampleDao().count())
                close()
            }
        }
}

@Entity
class HostSampleRow(
    @PrimaryKey val id: Long,
    val label: String,
)

@Dao
interface HostSampleDao {
    @Insert suspend fun insert(row: HostSampleRow)

    @Query("SELECT COUNT(*) FROM HostSampleRow")
    suspend fun count(): Int
}

@Database(entities = [HostSampleRow::class], version = 1, exportSchema = false)
abstract class HostSampleDatabase : RoomDatabase() {
    abstract fun sampleDao(): HostSampleDao
}
