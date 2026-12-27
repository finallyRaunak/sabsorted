// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Proves that Room's generated code builds and runs on a device, and shows how to test a DAO.
 * The database here is a sample; it is not part of the app.
 */
@RunWith(AndroidJUnit4::class)
class RoomSetupTest {
    private val database =
        Room
            .inMemoryDatabaseBuilder<SampleDatabase>(ApplicationProvider.getApplicationContext<Context>())
            .setDriver(AndroidSQLiteDriver())
            .build()

    @After
    fun closeDatabase() = database.close()

    @Test
    fun observedRowsIncludeAnInsertedRow() =
        runTest {
            val dao = database.sampleDao()

            dao.observeAll().test {
                assertEquals(emptyList<SampleRow>(), awaitItem())

                dao.insert(SampleRow(id = 1, label = "made up"))

                assertEquals(listOf(SampleRow(id = 1, label = "made up")), awaitItem())
            }
        }
}

// Internal, not private: the code Room generates is in another file and must see these.
// A real message entity must not be a data class like this one: its toString() would show the content.
@Entity
internal data class SampleRow(
    @PrimaryKey val id: Long,
    val label: String,
)

@Dao
internal interface SampleDao {
    @Insert
    suspend fun insert(row: SampleRow)

    @Query("SELECT * FROM SampleRow ORDER BY id")
    fun observeAll(): Flow<List<SampleRow>>
}

@Database(entities = [SampleRow::class], version = 1, exportSchema = false)
internal abstract class SampleDatabase : RoomDatabase() {
    abstract fun sampleDao(): SampleDao
}
