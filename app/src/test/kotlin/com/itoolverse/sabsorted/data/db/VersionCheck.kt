// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.room3.RoomDatabase
import androidx.room3.useReaderConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Makes a database of every version under [schemas] with one row in each table, opens it with [open] and looks
 * for every row and value again. Returns what is wrong, so an empty list means every version is kept.
 */
internal fun versionProblems(
    schemas: File,
    currentVersion: Int,
    work: File,
    open: (String) -> RoomDatabase,
): List<String> {
    val names = schemas.listFiles().orEmpty().map { it.name.removeSuffix(".json") }
    val versions = names.mapNotNull { it.toIntOrNull() }.sorted()
    if (versions != (1..currentVersion).toList()) return listOf("schema files $versions, not 1 to $currentVersion")
    return versions.flatMap { version ->
        val file = work.resolve("version-$version.db")
        val schema = Json(schemas.resolve("$version.json").readText()).value().child("database")
        val before = onFile(file) { create(it, schema, version) }
        val opened =
            runCatching {
                val database = open(file.path)
                try {
                    runBlocking { database.useReaderConnection { } }
                } finally {
                    database.close()
                }
            }
        if (opened.isFailure) {
            listOf("version $version cannot be opened")
        } else {
            onFile(file) { connection ->
                before.filter { (table, row) -> read(connection, table, row.keys) != listOf(row) }
            }.map { "version $version lost or changed a row of ${it.key}" }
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

private fun Any?.child(name: String): Any? = (this as Map<*, *>)[name]

private fun Any?.list(name: String): List<Any?> = child(name) as List<Any?>? ?: emptyList()

/** Returns the row written into each table, as column to value. */
private fun create(
    connection: SQLiteConnection,
    schema: Any?,
    version: Int,
): Map<String, Map<String, String>> {
    val rows =
        schema.list("entities").associate { entity ->
            val table = entity.child("tableName") as String

            fun run(sql: Any?) = connection.execSQL((sql as String).replace("\${TABLE_NAME}", table))
            run(entity.child("createSql"))
            entity.list("indices").forEach { run(it.child("createSql")) }
            val row =
                entity.list("fields").withIndex().associate { (position, field) ->
                    val column = field.child("columnName") as String
                    column to if (field.child("affinity") == "TEXT") "made-up-$column" else "${position + 1}"
                }
            connection.execSQL(
                "INSERT INTO `$table` (${row.keys.joinToString { "`$it`" }}) " +
                    "VALUES (${row.values.joinToString { "'$it'" }})",
            )
            table to row
        }
    schema.list("setupQueries").forEach { connection.execSQL(it as String) }
    connection.execSQL("PRAGMA user_version = $version")
    return rows
}

private fun read(
    connection: SQLiteConnection,
    table: String,
    columns: Set<String>,
): List<Map<String, String>>? =
    runCatching {
        connection.prepare("SELECT ${columns.joinToString { "`$it`" }} FROM `$table`").use { statement ->
            buildList {
                while (statement.step()) {
                    add(columns.withIndex().associate { (at, column) -> column to statement.getText(at) })
                }
            }
        }
    }.getOrNull()
