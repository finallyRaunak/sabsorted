// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Work that the script ends the process in the middle of, and how far it has come. The state is written before
// the work starts and every fifth of a second while it goes on.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import androidx.room3.useReaderConnection
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.RULE_VERSION
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private const val TICK_MS = 200L

/** Numbers only. A part that cannot be read is left out, so that the script sees it is missing. */
internal suspend fun stateOf(data: DataEntryPoint): Map<String, Long> {
    val state = LinkedHashMap<String, Long>()
    data.databases().derived { derived ->
        val dao = derived.dao()
        state["rows"] = dao.count().toLong()
        state["importFinished"] = if (dao.state(SyncKey.IMPORT_FINISHED) == null) 0 else 1
        state["importTotal"] = dao.state(SyncKey.IMPORT_TOTAL)?.toLongOrNull() ?: -1
        state["hasPosition"] = if (dao.state(SyncKey.IMPORT_POSITION) == null) 0 else 1
        state["applied"] = dao.state(SyncKey.APPLIED_CHANGE)?.toLongOrNull() ?: 0
        derived.useReaderConnection { connection ->
            connection.usePrepared(
                "SELECT SUM(rule_version < $RULE_VERSION), COUNT(*) - COUNT(DISTINCT kind || provider_id) FROM message",
            ) {
                it.step()
                state["stale"] = if (it.isNull(0)) 0 else it.getLong(0)
                state["doubled"] = it.getLong(1)
            }
        }
    }
    data.databases().user { user ->
        state["lastChange"] = user.dao().info()?.lastChange ?: 0
        var marked = 0L
        user.dao().everyNote { page ->
            marked +=
                page.count {
                    val at = it.markedSpamAt
                    val not = it.notSpamAt
                    at != null && (not == null || at > not)
                }
        }
        state["notesMarked"] = marked
        val lists = user.dao().senderRules()
        state["blocked"] = lists.count { it.list == SenderList.BLOCKED && it.removedAt == null }.toLong()
    }
    return state
}

/** Writes `before.json`, then keeps `now.json` up to date while [work] runs. */
internal suspend fun watched(
    context: Context,
    data: DataEntryPoint,
    work: suspend () -> Unit,
) = coroutineScope {
    val folder = dataDirectory(context)
    writeAtOnce(File(folder, "before.json"), json(stateOf(data)))
    var isDone = false
    val watch =
        launch {
            while (!isDone) {
                writeAtOnce(File(folder, "now.json"), json(stateOf(data)))
                delay(TICK_MS)
            }
        }
    work()
    isDone = true
    watch.join()
    writeAtOnce(File(folder, "now.json"), json(stateOf(data)))
}
