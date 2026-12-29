// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The Lab's commands on the data layer. Each returns at once and works on a thread of its own, so that no
// broadcast is held for minutes: its answer is the file `<command>.json`, written when it is done.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteStatement
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.parser.RULE_VERSION
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.concurrent.thread

private const val MMS_EVERY = 50
private const val HOLD_SECONDS = 5
private const val WAY_IN_COUNT = 20
private const val MEMORY_SECONDS = 600
private const val STILL_LIMIT = 300
private const val SECOND_MS = 1_000L

private class DataCall(
    val context: Context,
    val args: Bundle,
) {
    val data get() = dataOf(context)

    fun int(
        name: String,
        default: Int = 0,
    ) = args.getInt(name, default)

    // `am broadcast` sends a seed that fits an Int as one.
    @Suppress("DEPRECATION")
    val seed get() = (args.get("seed") as? Number)?.toLong() ?: 1L
}

private fun command(
    name: String,
    work: suspend DataCall.() -> Map<String, Any?>,
) = object : LabCommand {
    override val name = name

    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) {
        val call = DataCall(context, Bundle(args))
        val answer = File(dataDirectory(context), "$name.json").apply { delete() }
        val id = dataCommands.indexOfFirst { it.name == name }.toLong()
        thread {
            val from = SystemClock.elapsedRealtime()
            // The message of what was thrown is not kept: it could quote content. Its class alone is.
            val result =
                runCatching { runBlocking { call.work() } }
                    .onFailure { log.add(LabArea.DATA, LabStep.ERROR, id) }
                    .getOrElse { mapOf("failed" to 1, "thrown" to it.javaClass.simpleName) }
            val ms = SystemClock.elapsedRealtime() - from
            writeAtOnce(answer, json(result + ("ms" to ms)))
            log.add(LabArea.DATA, LabStep.RESULT, id, ms)
        }
    }
}

private suspend fun DataCall.fill(): Map<String, Any> {
    val count = int("count")
    val plan =
        fillPlan(count, int("mms-every", MMS_EVERY), int("big") == 1, seed, System.currentTimeMillis())
    val progress = File(dataDirectory(context), "progress.json")
    val written = DataWriter(context).write(plan) { writeAtOnce(progress, json(mapOf("added" to it))) }
    return mapOf("asked" to count, "added" to written, "seed" to seed)
}

private suspend fun DataCall.start(): Map<String, Any> {
    var answer = mapOf<String, Any>()
    watched(context, data) {
        val result = data.startup().run()
        if (result.isImportDue) awaitImport(data)
        answer =
            mapOf(
                "failedSteps" to result.failed.map { it.name },
                "hadAccess" to result.hadAccess,
                "importDue" to result.isImportDue,
            )
    }
    return answer
}

// The import runs on its own: watched until it ends, access goes, or nothing moves for minutes.
private suspend fun awaitImport(data: DataEntryPoint) {
    var rows = -1L
    var still = 0
    while (still < STILL_LIMIT && data.phone().isReady()) {
        val state = stateOf(data)
        if (state["importFinished"] == 1L) return
        still = if (state["rows"] == rows) still + 1 else 0
        rows = state["rows"] ?: rows
        delay(SECOND_MS)
    }
}

// Whether two messages, named as `s12`, are in one chat.
private suspend fun DataCall.sameChat(): Map<String, Any> {
    val wanted = listOf(checkNotNull(args.getString("id")), checkNotNull(args.getString("other")))
    val rows = everyRow(data).filter { MessageRef(it.kind, it.providerId).short() in wanted }
    return mapOf("rows" to rows.size, "same" to (rows.map { it.chatKey }.toSet().size == 1))
}

private suspend fun DataCall.staleAll(): Map<String, Any> {
    var changed = 0L
    data.lock().withLock {
        checkNotNull(
            data.databases().derived { derived ->
                derived.useWriterConnection { connection ->
                    connection.usePrepared("UPDATE message SET rule_version = ${RULE_VERSION - 1}") { it.step() }
                    connection.usePrepared("SELECT changes()") {
                        it.step()
                        changed = it.getLong(0)
                    }
                }
            },
        )
    }
    return mapOf("marked" to changed)
}

// So that the files on disk hold everything before the script damages them.
private suspend fun DataCall.checkpoint(): Map<String, Any> {
    val busy = mutableListOf<Long>()
    data.lock().withLock {
        data.databases().user { user ->
            user.useWriterConnection { it.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { s -> busy += s.first() } }
        }
        data.databases().derived { derived ->
            derived.useWriterConnection { it.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { s -> busy += s.first() } }
        }
    }
    return mapOf("busy" to busy.sum(), "databases" to busy.size)
}

private fun SQLiteStatement.first(): Long {
    step()
    return getLong(0)
}

private suspend fun DataCall.status(): Map<String, Any?> {
    val state = data.phoneState().state.first()
    return stateOf(data) +
        mapOf(
            "access" to data.phone().isReady(),
            "userDataSetAsideAt" to (state.userDataSetAsideAt ?: 0),
            "derivedLostAt" to (data.databases().user { it.dao().info()?.derivedLostAt ?: 0 }),
            "storeCount" to
                (data.store().count() as? StoreAnswer.Rows)?.value,
            "imported" to (data.databases().derived { it.dao().state(SyncKey.IMPORT_FINISHED) != null }),
        )
}

// An act on one message or its sender, named as `s12`, to follow what becomes of it.
private suspend fun DataCall.actOn(): Map<String, Any> {
    val ref = checkNotNull(args.getString("id"))
    val row = everyRow(data).single { MessageRef(it.kind, it.providerId).short() == ref }
    val handle = MessageHandle(MessageRef(row.kind, row.providerId), row.exactPrint)
    val decisions = data.decisions()
    val decided =
        when (args.getString("kind")) {
            "bin" -> decisions.moveToBin(listOf(handle))
            "star" -> decisions.setStarred(handle, true)
            "block" -> decisions.setOnList(checkNotNull(row.senderKey), SenderList.BLOCKED, true)
            else -> error("unknown")
        }
    return mapOf("done" to (decided.outcome == DecisionOutcome.DONE))
}

internal val dataCommands: List<LabCommand> =
    listOf(
        command("data-fill") { fill() },
        command("data-empty") { mapOf("removed" to DataWriter(context).empty()) },
        command("data-start") { start() },
        command("data-import-now") {
            var end = -1
            watched(context, data) { end = data.firstImport().run().ordinal }
            mapOf("end" to end)
        },
        command("data-pass") { mapOf("end" to data.sync().onAppOpened().ordinal) },
        command("data-rebuild") {
            var end = -1
            watched(context, data) { end = data.rebuild().run().ordinal }
            mapOf("end" to end)
        },
        command("data-stale-all") { staleAll() },
        command("data-clean-index") {
            mapOf("clean" to data.lock().withLock { IndexCleaner(data.databases()).run() })
        },
        command("data-checkpoint") { checkpoint() },
        command("data-status") { status() },
        command("data-quick") {
            quickCompare(data.databases(), AndroidRawStore(context.contentResolver), RULE_VERSION)
        },
        command("data-decide") { decide(data, seed) },
        command("data-act") {
            if (args.getString("id") != null) {
                actOn()
            } else {
                actOnBigChat(context, data, checkNotNull(args.getString("kind")), int("count", BIG_CHAT))
            }
        },
        command("data-chats") { sameChat() },
        command("data-check") {
            val result = data.check(context).run()
            writeAtOnce(File(dataDirectory(context), "listed.txt"), result.listed.joinToString("") { "$it\n" })
            mapOf("fits" to result.fits, "faults" to result.faults) + result.numbers
        },
        command("data-digest") {
            val digests = checkNotNull(digestsOf(data.databases(), data.store()))
            mapOf("decisions" to digests.decisions, "everything" to digests.everything, "notes" to digests.rows)
        },
        command("data-lists") { timeLists(data) },
        command("data-hold") { hold(context, data, int("seconds", HOLD_SECONDS)) },
        command("data-way-in") { wayIn(context, data, int("count", WAY_IN_COUNT)) },
        command("data-memory") { sampleMemory(context, int("seconds", MEMORY_SECONDS)) },
        command("data-probes") { addProbes(context) },
        command("data-remove-probe") { removeProbe(context) },
        command("data-find") { findProbes(context, data) },
        command("data-twins") { addTwins(context) },
    )
