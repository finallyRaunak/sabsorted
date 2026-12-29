// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Whether the rows have caught up with the store and the decisions. It reads only, so asking it while the app
// is open changes nothing of what the app does by itself. All its numbers are 0 once they have.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessageRef

private const val PAGE = 500

internal suspend fun quickCompare(
    databases: DatabaseAccess,
    raw: RawStore,
    ruleVersion: Int,
): Map<String, Long> {
    val names = "unread missing extra doubled dateDiffers boxDiffers readDiffers threadDiffers"
    val numbers = LinkedHashMap<String, Long>()
    names.split(' ').forEach { numbers[it] = 0 }

    fun add(name: String) {
        numbers[name] = numbers.getValue(name) + 1
    }
    val messages = raw.messages()
    val rows = allRows(databases)
    if (messages == null || rows == null) {
        add("unread")
    } else {
        val rowAt = HashMap<MessageRef, MessageRow>()
        rows.forEach { if (rowAt.put(MessageRef(it.kind, it.providerId), it) != null) add("doubled") }
        messages.forEach {
            val row = rowAt.remove(it.ref)
            if (row == null) add("missing") else differences(it, row).forEach(::add)
        }
        numbers["extra"] = rowAt.size.toLong()
        numbers["stale"] = rows.count { it.ruleVersion < ruleVersion }.toLong()
    }
    val behind = behind(databases)
    if (behind == null) add("unread") else numbers.putAll(behind)
    return numbers
}

private fun differences(
    message: RawMessage,
    row: MessageRow,
) = listOfNotNull(
    "dateDiffers".takeIf { row.dateMs != message.dateMs },
    "boxDiffers".takeIf { row.box != message.box },
    "readDiffers".takeIf { row.isRead != message.isRead },
    "threadDiffers".takeIf { row.threadId != message.threadId },
)

// What derived.db has not yet taken in of user.db and the store's import. Null when either cannot be read.
private suspend fun behind(databases: DatabaseAccess): Map<String, Long>? =
    databases.user { it.dao().info() }?.let { info ->
        databases
            .derived {
                listOf(SyncKey.APPLIED_CHANGE, SyncKey.GENERATION_ID, SyncKey.IMPORT_FINISHED)
                    .map { key -> it.dao().state(key) }
            }?.let { state ->
                mapOf(
                    "changesNotApplied" to (info.lastChange - (state[0]?.toLongOrNull() ?: 0)).coerceAtLeast(0),
                    "generationDiffers" to if (state[1] == info.generationId) 0L else 1L,
                    "importUnfinished" to if (state[2] == null) 1L else 0L,
                )
            }
    }

private suspend fun allRows(databases: DatabaseAccess): List<MessageRow>? {
    val all = mutableListOf<MessageRow>()
    var after = 0L
    do {
        val page = databases.derived { it.dao().allRows(after, PAGE) } ?: return null
        all += page
        after = page.lastOrNull()?.rowId ?: after
    } while (page.size == PAGE)
    return all
}
