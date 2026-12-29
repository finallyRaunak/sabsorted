// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.room3.ColumnInfo
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.user.USER_VERSION
import com.itoolverse.sabsorted.data.user.UserDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SchemaVersionsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun everyVersionOfTheDecisionDatabaseKeepsEveryRow() {
        val schemas = File("schemas/${UserDatabase::class.java.name}")

        val problems = versionProblems(schemas, USER_VERSION, folder.root) { openUser(it) }

        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun aVersionWithoutAMigrationIsFound() {
        val problems = versionProblems(madeUpSchemas(), 2, folder.newFolder()) { madeUp(it, null) }

        assertEquals(listOf("version 1 cannot be opened"), problems)
    }

    @Test
    fun theSameVersionsPassWithTheirMigration() {
        val problems = versionProblems(madeUpSchemas(), 2, folder.newFolder()) { madeUp(it, AddColour) }

        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun aMigrationThatDropsARowIsFound() {
        val problems = versionProblems(madeUpSchemas(), 2, folder.newFolder()) { madeUp(it, AddColourAndEmpty) }

        assertEquals(listOf("version 1 lost or changed a row of thing"), problems)
    }

    @Test
    fun aMissingSchemaFileIsFound() {
        val schemas = madeUpSchemas()
        schemas.resolve("1.json").delete()

        val problems = versionProblems(schemas, 2, folder.newFolder()) { madeUp(it, AddColour) }

        assertEquals(listOf("schema files [2], not 1 to 2"), problems)
    }

    private fun madeUp(
        path: String,
        migration: Migration?,
    ): MadeUpDatabase {
        val builder = Room.databaseBuilder<MadeUpDatabase>(name = path)
        builder.setDriver(BundledSQLiteDriver())
        builder.setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        migration?.let { builder.addMigrations(it) }
        return builder.build()
    }

    private fun madeUpSchemas(): File {
        val schemas = folder.newFolder()
        val label = """{"columnName": "label", "affinity": "TEXT"}"""
        val colour = """{"columnName": "colour", "affinity": "TEXT"}"""

        fun write(
            version: Int,
            columns: String,
            fields: String,
        ) = schemas.resolve("$version.json").writeText(
            """
            {"database": {"entities": [{
              "tableName": "thing",
              "createSql": "CREATE TABLE IF NOT EXISTS `$\{TABLE_NAME}` ($columns, PRIMARY KEY(`id`))",
              "fields": [{"columnName": "id", "affinity": "INTEGER"}, $fields]
            }]}}
            """.trimIndent().replace("$\\{", "\${"),
        )
        write(1, "`id` INTEGER NOT NULL, `label` TEXT NOT NULL", label)
        write(2, "`id` INTEGER NOT NULL, `label` TEXT NOT NULL, `colour` TEXT", "$label, $colour")
        return schemas
    }
}

private object AddColour : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE thing ADD COLUMN colour TEXT")
    }
}

private object AddColourAndEmpty : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        AddColour.migrate(connection)
        connection.execSQL("DELETE FROM thing")
    }
}

@Entity(tableName = "thing")
class MadeUpThingRow(
    @PrimaryKey val id: Long,
    val label: String,
    @ColumnInfo(name = "colour") val colour: String?,
)

@Database(entities = [MadeUpThingRow::class], version = 2, exportSchema = false)
abstract class MadeUpDatabase : RoomDatabase()
