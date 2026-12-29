// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.db.DatabaseKeeper
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.user.USER_VERSION
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Every version of the decision database, made from its committed schema with a row in every table, opens
 * through the app's own keeper with Android's build of SQLite. A version with no migration does not open.
 */
@RunWith(AndroidJUnit4::class)
class DecisionSchemaVersionsTest {
    private val folder =
        File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "schema-versions").apply {
            deleteRecursively()
            mkdirs()
        }
    private val schemas = UserDatabase::class.java.name
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    @After
    fun remove() {
        folder.deleteRecursively()
    }

    @Test
    fun everyVersionKeepsEveryRow() {
        val versions =
            assets
                .list(schemas)
                .orEmpty()
                .map { it.removeSuffix(".json").toInt() }
                .sorted()
        assertEquals((1..USER_VERSION).toList(), versions)

        versions.forEach { version ->
            val at = File(folder, "$version").apply { mkdirs() }
            val rows = make(File(at, "user.db"), version, version)
            assertTrue(rows.isNotEmpty())

            val kept = Kept(at)
            assertNotNull("version $version did not open", kept.open())

            onFile(File(at, "user.db")) { connection ->
                rows.forEach { (table, row) ->
                    assertTrue(
                        "version $version lost or changed a row of $table",
                        row in read(connection, table, row.keys),
                    )
                }
            }
            assertNull(kept.saved.userDataSetAsideAt)
        }
    }

    @Test
    fun aVersionWithoutAMigrationDoesNotOpenAndTheFileStaysAsItWas() {
        val file = File(folder, "user.db")
        make(file, USER_VERSION, USER_VERSION + 1)
        val before = file.readBytes()

        val kept = Kept(folder)

        assertNull(kept.open())
        assertArrayEquals(before, file.readBytes())
        assertTrue(File(folder, "damaged").list().isNullOrEmpty())
        assertNull(kept.saved.userDataSetAsideAt)
    }

    private class Kept(
        private val at: File,
    ) : PhoneStateRepository {
        var saved = PhoneState()
            private set

        override val state: Flow<PhoneState> get() = flowOf(saved)

        override suspend fun update(change: (PhoneState) -> PhoneState): Boolean {
            saved = change(saved)
            return true
        }

        /** Null when the keeper gives no database. */
        fun open(): Boolean? {
            val keeper = DatabaseKeeper(at, File(at, "damaged"), this)
            return try {
                runBlocking { keeper.user { database -> database.dao().info() != null } }
            } finally {
                keeper.close()
            }
        }
    }

    /** A database of the schema of [version] that says it is of [says]. Returns the row written into each table. */
    private fun make(
        file: File,
        version: Int,
        says: Int,
    ): Map<String, Map<String, String>> {
        val text = assets.open("$schemas/$version.json").bufferedReader().use { it.readText() }
        val schema = JSONObject(text).getJSONObject("database")
        return onFile(file) { connection ->
            val rows =
                schema.getJSONArray("entities").objects().associate { entity ->
                    val table = entity.getString("tableName")
                    val indices = entity.optJSONArray("indices")?.objects().orEmpty()
                    (listOf(entity) + indices).forEach {
                        connection.execSQL(it.getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                    val row =
                        entity.getJSONArray("fields").objects().withIndex().associate { (position, field) ->
                            val column = field.getString("columnName")
                            val text = field.getString("affinity") == "TEXT"
                            column to if (text) "made-up-$column" else "${position + 1}"
                        }
                    connection.execSQL(
                        "INSERT INTO `$table` (${row.keys.joinToString { "`$it`" }}) " +
                            "VALUES (${row.values.joinToString { "'$it'" }})",
                    )
                    table to row
                }
            val setup = schema.getJSONArray("setupQueries")
            repeat(setup.length()) { connection.execSQL(setup.getString(it)) }
            connection.execSQL("PRAGMA user_version = $says")
            rows
        }
    }

    private fun read(
        connection: SQLiteConnection,
        table: String,
        columns: Set<String>,
    ): List<Map<String, String>> =
        connection.prepare("SELECT ${columns.joinToString { "`$it`" }} FROM `$table`").use { statement ->
            buildList {
                while (statement.step()) {
                    add(columns.withIndex().associate { (at, column) -> column to statement.getText(at) })
                }
            }
        }

    private fun <T> onFile(
        file: File,
        work: (SQLiteConnection) -> T,
    ): T {
        val connection = BundledSQLiteDriver().open(file.path)
        return try {
            work(connection)
        } finally {
            connection.close()
        }
    }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
}
