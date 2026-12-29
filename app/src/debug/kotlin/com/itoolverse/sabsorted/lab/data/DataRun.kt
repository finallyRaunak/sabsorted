// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Work that the script ends the process in the middle of, and how far it has come. The state is written before
// the work starts and every fifth of a second while it goes on.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import androidx.room3.useReaderConnection
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.sync.positionFrom
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private const val TICK_MS = 200L
private const val PAGE = 500

/** Numbers only. A part that cannot be read is left out, so that the script sees it is missing. */
internal suspend fun stateOf(data: DataEntryPoint): Map<String, Long> {
    val state = LinkedHashMap<String, Long>()
    data.databases().derived { derived ->
        val dao = derived.dao()
        state["rows"] = dao.count().toLong()
        state["importFinished"] = if (dao.state(SyncKey.IMPORT_FINISHED) == null) 0 else 1
        state["importTotal"] = dao.state(SyncKey.IMPORT_TOTAL)?.toLongOrNull() ?: -1
        val position = dao.state(SyncKey.IMPORT_POSITION)
        state["hasPosition"] = if (position == null) 0 else 1
        // The time of the oldest SMS read so far: the import goes from new to old.
        state["positionMs"] = positionFrom(position).sms?.dateMs ?: -1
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
        user.dao().everyNote { page -> marked += page.count { it.isMarked } }
        state["notesMarked"] = marked
        state["blocked"] =
            user
                .dao()
                .senderRules()
                .count { it.isBlock }
                .toLong()
    }
    bigChatState(data, state)
    return state
}

private val MessageDecisionRow.isMarked: Boolean
    get() {
        val marked = markedSpamAt
        val not = notSpamAt
        return marked != null && (not == null || marked > not)
    }

private val SenderRuleRow.isBlock get() = list == SenderList.BLOCKED && removedAt == null

// How much of the large chat is marked, and whether its sender is blocked.
private suspend fun bigChatState(
    data: DataEntryPoint,
    state: MutableMap<String, Long>,
) {
    val number = phoneSender(BIG_CHAT_NUMBER)
    val rows = mutableListOf<Long>()
    var key: String? = null
    data.databases().derived { derived ->
        derived.useReaderConnection { connection ->
            connection.usePrepared("SELECT provider_id, sender_key FROM message WHERE sender_key LIKE ?") {
                it.bindText(1, "%$number")
                while (it.step()) {
                    rows += it.getLong(0)
                    key = it.getText(1)
                }
            }
        }
    }
    data.databases().user { user ->
        state["bigMarked"] =
            rows.chunked(PAGE).sumOf { ids -> user.dao().notesAt(MessageKind.SMS, ids).count { it.isMarked } }.toLong()
        state["bigBlocked"] =
            user
                .dao()
                .senderRules()
                .count { it.isBlock && it.senderKey == key }
                .toLong()
    }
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
