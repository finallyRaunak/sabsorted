// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What the script needs to know of the database files. The app is asked, as not every device has a tool that
// opens them.

package com.itoolverse.sabsorted.lab.data

import androidx.room3.RoomDatabase
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteStatement

private suspend fun RoomDatabase.number(
    sql: String,
    bytes: ByteArray? = null,
): Long =
    useReaderConnection { connection ->
        connection.usePrepared(sql) {
            bytes?.let { value -> it.bindBlob(1, value) }
            it.first()
        }
    }

private fun SQLiteStatement.first(): Long {
    step()
    return getLong(0)
}

private const val ROOT = "SELECT rootpage FROM sqlite_master WHERE name = "

/**
 * So that the files on disk hold everything before the script damages them. Also the first page of the main
 * table of each, to be overwritten.
 */
internal suspend fun checkpoint(data: DataEntryPoint): Map<String, Any> {
    val busy = mutableListOf<Long>()
    var messageRoot = 0L
    var decisionRoot = 0L
    data.lock().withLock {
        data.databases().user { user ->
            decisionRoot = user.number("$ROOT'message_decision'")
            user.useWriterConnection { it.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { s -> busy += s.first() } }
        }
        data.databases().derived { derived ->
            messageRoot = derived.number("$ROOT'message'")
            derived.useWriterConnection { it.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { s -> busy += s.first() } }
        }
    }
    return mapOf(
        "busy" to busy.sum(),
        "databases" to busy.size,
        "messageRoot" to messageRoot,
        "decisionRoot" to decisionRoot,
    )
}

/** The nodes of the full-text index itself that hold the bytes of [end], apart from its copy of the text. */
internal suspend fun indexNodesWith(
    data: DataEntryPoint,
    end: String,
): Long {
    val bytes = end.toByteArray()
    return checkNotNull(
        data.databases().derived {
            it.number("SELECT COUNT(*) FROM search_index_segdir WHERE instr(root, ?) > 0", bytes) +
                it.number("SELECT COUNT(*) FROM search_index_segments WHERE instr(block, ?) > 0", bytes)
        },
    )
}
