// The working file of a pairing: record numbers, ids and prints, never a text or an address. So that no list of
// all messages is held in memory. Deleted when the work is over, and at the next start.

package com.itoolverse.sabsorted.backup.restore

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import java.io.Closeable
import java.io.File

private val TABLES =
    listOf(
        // One row for each message of the file. [pair_id] is its message on the phone, null while it is to be added.
        // [cut] where the record does not hold its message as it was, and [claim] is then the print it names for
        // the whole one, where that is borne out.
        "CREATE TABLE file (n INTEGER PRIMARY KEY, kind TEXT, fp TEXT, print TEXT, bare TEXT, claim TEXT, " +
            "cut INTEGER, pair_id INTEGER, " +
            "is_compatible INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX file_print ON file (print)",
        "CREATE INDEX file_pair ON file (kind, pair_id)",
        "CREATE TABLE phone (kind TEXT, id INTEGER, print TEXT, bare TEXT, xml_print TEXT, " +
            "fp TEXT, date_ms INTEGER, " +
            "paired INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (kind, id))",
        // Each holds what its search asks for, and the id it is after: of the other indexes SQLite would take one by
        // kind alone, and look through every message for each of them.
        "CREATE INDEX phone_print ON phone (kind, print, paired, id)",
        "CREATE INDEX phone_bare ON phone (kind, bare, paired, id)",
        "CREATE INDEX phone_xml ON phone (kind, xml_print, paired, id)",
        "CREATE INDEX phone_fp ON phone (kind, fp, paired, id)",
        "CREATE INDEX phone_date ON phone (kind, date_ms)",
        // Who could pair without being the exact same, decided once every record has been seen.
        "CREATE TABLE compatible (n INTEGER, kind TEXT, id INTEGER)",
        "CREATE INDEX compatible_n ON compatible (n)",
        "CREATE INDEX compatible_id ON compatible (kind, id)",
        "CREATE TABLE crowded (kind TEXT, fp TEXT)",
        "CREATE INDEX crowded_fp ON crowded (kind, fp)",
        // Who a message with parts left out could be.
        "CREATE TABLE fit (n INTEGER, id INTEGER)",
        "CREATE INDEX fit_n ON fit (n)",
        // Which choices of the file hide the message of record n.
        "CREATE TABLE note (n INTEGER, decided INTEGER, binned INTEGER, archived INTEGER, spam INTEGER)",
        "CREATE INDEX note_n ON note (n)",
        // The prints of the choices that name no message of the file, as they come.
        "CREATE TABLE orphan (print TEXT, decided INTEGER, binned INTEGER, archived INTEGER, spam INTEGER)",
        "CREATE INDEX orphan_print ON orphan (print)",
    )

internal class Scratch private constructor(
    private val connection: SQLiteConnection,
    private val file: File,
) : Closeable {
    fun run(
        sql: String,
        vararg values: Any?,
    ) {
        statement(sql, values) { it.step() }
    }

    fun <T> rows(
        sql: String,
        vararg values: Any?,
        read: (SQLiteStatement) -> T,
    ): List<T> =
        statement(sql, values) {
            buildList { while (it.step()) add(read(it)) }
        }

    fun number(
        sql: String,
        vararg values: Any?,
    ): Long? = rows(sql, *values) { if (it.isNull(0)) null else it.getLong(0) }.firstOrNull()

    private fun <T> statement(
        sql: String,
        values: Array<out Any?>,
        work: (SQLiteStatement) -> T,
    ): T =
        connection.prepare(sql).use { statement ->
            values.forEachIndexed { index, value ->
                when (value) {
                    null -> statement.bindNull(index + 1)
                    is Long -> statement.bindLong(index + 1, value)
                    is Int -> statement.bindLong(index + 1, value.toLong())
                    is Boolean -> statement.bindLong(index + 1, if (value) 1 else 0)
                    else -> statement.bindText(index + 1, value.toString())
                }
            }
            work(statement)
        }

    override fun close() {
        connection.close()
        delete(file)
    }

    companion object {
        /** A new, empty one at [file]. */
        fun open(
            driver: SQLiteDriver,
            file: File,
        ): Scratch {
            file.parentFile?.mkdirs()
            delete(file)
            val scratch = Scratch(driver.open(file.path), file)
            // Nothing in it is worth a flush to disk.
            scratch.run("PRAGMA synchronous = OFF")
            scratch.run("PRAGMA journal_mode = MEMORY")
            TABLES.forEach { scratch.run(it) }
            return scratch
        }

        fun delete(file: File) {
            listOf("", "-journal", "-wal", "-shm").forEach { File(file.path + it).delete() }
        }
    }
}
