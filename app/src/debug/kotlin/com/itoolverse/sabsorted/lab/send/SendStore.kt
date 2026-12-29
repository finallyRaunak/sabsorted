// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One send, as the lab keeps it. It prints ids only. */
class SendRecord(
    val id: Long,
    val number: String,
    val text: String,
    var subId: Int,
) {
    var dateMillis = 0L
    var state = SendState.UNDO_WAIT
    var reason = Reason.NONE
    var rowId = 0L
    var attempt = 1
    var owner = 0L
    var undoUntil = 0L
    var handedAt = 0L
    var boot = 0
    var wantDelivery = false
    var parts = mutableListOf<PartResult>()

    override fun toString() = "SendRecord(id=$id)"
}

class SendData {
    var undoSeconds = 0
    var wantDelivery = false
    var lastId = 0L
    val drafts = linkedMapOf<String, String>()
    val sends = mutableListOf<SendRecord>()

    fun newId(nowMillis: Long): Long = maxOf(lastId + 1, nowMillis).also { lastId = it }

    fun send(id: Long): SendRecord? = sends.firstOrNull { it.id == id }

    override fun toString() = "SendData(sends=${sends.size})"
}

/** Text given back never overwrites newer text: it goes first. */
internal fun merged(
    returned: String,
    newer: String?,
): String = if (newer.isNullOrEmpty()) returned else "$returned\n$newer"

/**
 * The lab's own record of sends, their parts and the drafts, in one file. Every change is written
 * beside it, forced to disk and renamed over it, so a kill leaves the old record or the new one.
 */
class SendStore(
    private val file: File,
    private val beforeWrite: () -> Unit = {},
) {
    fun read(): SendData = synchronized(lock) { load() }

    /** Runs [change] on the record and saves it, as one transaction. Throws if it cannot be saved. */
    fun <T> edit(change: SendData.() -> T): T {
        val result =
            synchronized(lock) {
                val data = load()
                data.change().also { save(data) }
            }
        revision.update { it + 1 }
        return result
    }

    fun clear() {
        synchronized(lock) { file.delete() }
        revision.update { it + 1 }
    }

    private fun load(): SendData {
        if (!file.exists()) return SendData()
        return DataInputStream(file.inputStream().buffered()).use { it.readData() }
    }

    private fun save(data: SendData) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { it.writeData(data) }
        beforeWrite()
        file.parentFile?.mkdirs()
        val temporary = File(file.path + ".tmp")
        FileOutputStream(temporary).use {
            it.write(bytes.toByteArray())
            it.fd.sync()
        }
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private val lock = Any()
        private val revision = MutableStateFlow(0)

        /** Goes up with every change, for a screen to read again. */
        val changes: StateFlow<Int> = revision
    }
}

// Text goes in as a length and bytes: writeUTF stops at 64 KiB.
private fun DataOutputStream.writeText(text: String) {
    val bytes = text.toByteArray()
    writeInt(bytes.size)
    write(bytes)
}

private fun DataInputStream.readText(): String = ByteArray(readInt()).also { readFully(it) }.decodeToString()

private fun DataOutputStream.writeData(data: SendData) {
    writeInt(data.undoSeconds)
    writeBoolean(data.wantDelivery)
    writeLong(data.lastId)
    writeInt(data.drafts.size)
    data.drafts.forEach { (number, text) ->
        writeText(number)
        writeText(text)
    }
    writeInt(data.sends.size)
    data.sends.forEach { writeRecord(it) }
}

private fun DataInputStream.readData(): SendData {
    val data = SendData()
    data.undoSeconds = readInt()
    data.wantDelivery = readBoolean()
    data.lastId = readLong()
    repeat(readInt()) { data.drafts[readText()] = readText() }
    repeat(readInt()) { data.sends += readRecord() }
    return data
}

private fun DataOutputStream.writeRecord(record: SendRecord) {
    writeLong(record.id)
    writeText(record.number)
    writeText(record.text)
    writeInt(record.subId)
    writeLong(record.dateMillis)
    writeInt(record.state.ordinal)
    writeInt(record.reason.ordinal)
    writeLong(record.rowId)
    writeInt(record.attempt)
    writeLong(record.owner)
    writeLong(record.undoUntil)
    writeLong(record.handedAt)
    writeInt(record.boot)
    writeBoolean(record.wantDelivery)
    writeInt(record.parts.size)
    record.parts.forEach {
        writeInt(it.attempt)
        writeInt(it.part)
        writeBoolean(it.result != null)
        writeInt(it.result ?: 0)
        writeInt(it.delivery.ordinal)
    }
}

private fun DataInputStream.readRecord(): SendRecord {
    val record = SendRecord(id = readLong(), number = readText(), text = readText(), subId = readInt())
    record.dateMillis = readLong()
    record.state = SendState.entries[readInt()]
    record.reason = Reason.entries[readInt()]
    record.rowId = readLong()
    record.attempt = readInt()
    record.owner = readLong()
    record.undoUntil = readLong()
    record.handedAt = readLong()
    record.boot = readInt()
    record.wantDelivery = readBoolean()
    repeat(readInt()) {
        val attempt = readInt()
        val part = readInt()
        val answered = readBoolean()
        val result = readInt()
        record.parts += PartResult(attempt, part, result.takeIf { answered }, DeliveryResult.entries[readInt()])
    }
    return record
}
