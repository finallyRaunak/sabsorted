// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.testLog
import java.io.File
import java.io.IOException

internal const val NUMBER = "+915550000001"

/** Android as the send steps see it, made up. [calls] keeps the order of what was asked of it. */
internal class FakeSendPlatform : SendPlatform {
    val calls = mutableListOf<String>()
    val rows = mutableMapOf<Long, Int>()
    var allowed = true
    var roleHeld = true
    var sims = listOf(1)
    var refuseInsert = false
    var refuseBox = false
    var now = 1_000L
    var boot = 3
    var onSend: () -> Unit = {}
    var onFind: () -> Unit = {}
    private var nextRow = 100L

    override fun isAllowed() = allowed

    override fun isRoleHeld() = roleHeld

    override fun activeSims() = sims

    override fun defaultSim() = -1

    override fun elapsedMillis() = now

    override fun wallMillis() = 5_000L

    override fun bootCount() = boot

    override fun insertFailedRow(record: SendRecord): Long {
        calls += "insert"
        if (refuseInsert) return 0
        rows[++nextRow] = BOX_FAILED
        return nextRow
    }

    override fun findRow(
        record: SendRecord,
        claimed: Set<Long>,
    ): Long {
        val found = rows.keys.firstOrNull { it !in claimed } ?: 0
        onFind()
        return found
    }

    override fun setBox(
        record: SendRecord,
        box: Int,
    ): Int {
        calls += "box $box"
        if (refuseBox || record.rowId !in rows) return 0
        rows[record.rowId] = box
        return 1
    }

    override fun deleteRow(record: SendRecord): Int {
        calls += "delete"
        return if (rows.remove(record.rowId) == null) 0 else 1
    }

    override fun divide(
        text: String,
        subId: Int,
    ) = text.chunked(PART)

    override fun send(
        record: SendRecord,
        parts: List<String>,
    ) {
        calls += "send ${parts.size}"
        onSend()
    }

    private companion object {
        const val PART = 10
    }
}

/** A store, a log and a sender on the fake, in [folder]. [failWrites] stands for a full phone. */
internal class SendBench(
    folder: File,
) {
    var failWrites = false
    val platform = FakeSendPlatform()
    val store = SendStore(File(folder, "send.bin")) { if (failWrites) throw IOException("full") }
    val log = testLog(File(folder, "events.csv"))
    val sender = SmsSender(store, log, platform, process = 11)

    fun records() = store.read().sends

    fun record(id: Long) = records().first { it.id == id }

    fun draft() = store.read().drafts[NUMBER]

    fun values(step: LabStep) = log.read().filter { it.step == step }.map { it.value }
}
