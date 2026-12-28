// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCrash
import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

// The values of the NOTICE records.
const val NOTICE_SAVED = 1L
const val NOTICE_REPEAT = 2L
const val NOTICE_UNREADABLE = 3L
const val NOTICE_REFUSED = 4L
const val NOTICE_OTHER = 5L

// The bits of the VERIFIED record: which columns of the notice read back as written.
private const val SAME_TRANSACTION = 1L
private const val SAME_LOCATION = 2L
private const val SAME_SIM = 4L
private const val SAME_EXPIRY = 8L
private const val SAME_SIZE = 16L

/** Android answers a fetch that worked with Activity.RESULT_OK. */
private const val RESULT_OK = -1
private const val RESULT_UNIT = 1_000L
private const val MILLIS = 1_000L
private const val MAX_FILE = 8L * 1024 * 1024

/** What became of a notice. The ordinal is the value of a RECOVERED record. */
enum class PictureState {
    /** The notice stays and there is no whole file. */
    WAITING,

    /** One whole message is shown and the notice is gone. */
    READY,

    /** The store refused a write or gave something else back. The notice stays. */
    FAILED,
    EXPIRED,

    /** There is no such notice. */
    GONE,

    /** The store could not be asked, so nothing was touched. */
    LOOKUP_FAILED,
}

/** What the steps ask of Android's MMS service. */
interface PictureTransport {
    /** Asks Android to fetch [url] into [file]. */
    fun download(
        noticeId: Long,
        attempt: Int,
        url: String,
        file: File,
        subId: Int,
    )

    /** Tells the server, once, that the message of [url] arrived. */
    fun acknowledge(
        noticeId: Long,
        url: String,
        message: ByteArray,
        subId: Int,
    )

    /** Takes back what Android was allowed to do with [file]. */
    fun release(file: File)
}

/**
 * What the lab keeps for one notice from its first fetch on: the notice as it was, so that its
 * message can be finished after the row is gone, the fetches asked for, our id for the written
 * row, and whether that message was confirmed. The files carry [key], made of the row id, the
 * transaction id and the address, so that no other notice's files are ever taken for this one's.
 */
private class Operation(
    var notice: StoredNotice,
    var attempt: Int = 0,
    var writeId: String = "",
    var committed: Boolean = false,
    var alerted: Boolean = false,
    var acknowledged: Boolean = false,
) {
    val key = keyOf(notice)

    fun bytes(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeLong(notice.id)
            it.writeUTF(notice.transactionId)
            it.writeUTF(notice.contentLocation)
            it.writeBoolean(notice.sender != null)
            it.writeUTF(notice.sender.orEmpty())
            it.writeInt(notice.subId)
            it.writeLong(notice.expiresAt)
            it.writeLong(notice.size)
            it.writeLong(notice.dateSeconds)
            it.writeInt(attempt)
            it.writeUTF(writeId)
            it.writeBoolean(committed)
            it.writeBoolean(alerted)
            it.writeBoolean(acknowledged)
        }
        return bytes.toByteArray()
    }
}

private fun keyOf(notice: StoredNotice): String {
    val told = "${notice.transactionId} ${notice.contentLocation}".hashCode()
    return "${notice.id}_${Integer.toHexString(told)}"
}

private fun readOperation(file: File): Operation =
    DataInputStream(file.inputStream().buffered()).use {
        val id = it.readLong()
        val transactionId = it.readUTF()
        val contentLocation = it.readUTF()
        val hasSender = it.readBoolean()
        val sender = it.readUTF().takeIf { _ -> hasSender }
        val subId = it.readInt()
        val expiresAt = it.readLong()
        val size = it.readLong()
        val notice = StoredNotice(id, transactionId, contentLocation, sender, subId, expiresAt, size, it.readLong())
        Operation(notice, it.readInt(), it.readUTF(), it.readBoolean(), it.readBoolean(), it.readBoolean())
    }

/**
 * The steps of DATA-20. A message is shown only once its row left the hidden state, which happens
 * in one write and only after every part read back as fetched. So after a kill at any step, a row
 * with our id in the hidden state is half written or not yet checked, and is written again from
 * the file; a row in the inbox is whole. Nothing here depends on memory.
 */
@Suppress("TooManyFunctions", "LongParameterList")
class PictureMessages(
    private val store: MmsStore,
    private val directory: File,
    private val alerts: PictureAlerts,
    private val transport: PictureTransport,
    private val flags: LabFlags,
    private val log: LabLog,
    private val now: () -> Long,
) {
    fun onNotice(
        bytes: ByteArray,
        subId: Int,
    ) = synchronized(lock) {
        flags.reached(KillPoint.BEFORE_SAVE)
        // Delivery and read reports arrive the same way, and are not messages.
        if (isOtherPush(bytes)) return@synchronized record(LabStep.NOTICE, 0, NOTICE_OTHER)
        val notice = readNotice(bytes) ?: return@synchronized hold(bytes, NOTICE_UNREADABLE)
        val repeated = repeatOf(notice, subId)
        if (repeated != null) {
            // A kill may have left the notice without its sender.
            if (repeated.sender == null) notice.from?.let { store.addSender(repeated.id, it) }
            record(LabStep.NOTICE, repeated.id, NOTICE_REPEAT)
            return@synchronized
        }
        val nowSeconds = now()
        val id = store.insertNotice(notice, subId, nowSeconds)
        if (id <= 0) return@synchronized hold(bytes, NOTICE_REFUSED)
        record(LabStep.NOTICE, id, NOTICE_SAVED)
        flags.reached(KillPoint.AFTER_SAVE)
        val saved = find(id)
        record(LabStep.VERIFIED, id, sameColumns(saved, notice, subId, nowSeconds))
        alertWaiting(id, saved?.dateSeconds ?: nowSeconds)
        saved?.let(::fetch)
    }

    /** Android's answer to a fetch. The file is what counts: a whole one is used whatever it says. */
    fun onFetched(
        noticeId: Long,
        resultCode: Int,
        httpStatus: Int,
        attempt: Int = 1,
    ) = synchronized(lock) {
        val code = if (resultCode == RESULT_OK) 0L else resultCode + 1L
        record(LabStep.FETCH_RESULT, noticeId, code * RESULT_UNIT + httpStatus)
        // Android is done with this attempt's file, whatever became of it.
        operations().filter { it.notice.id == noticeId }.forEach { transport.release(file(it, attempt)) }
        record(LabStep.RECOVERED, noticeId, finish(noticeId).ordinal.toLong())
    }

    /** Finishes what the store and the files hold. With [fetch], asks again for what still waits. */
    fun recover(fetch: Boolean) =
        synchronized(lock) {
            val notices = store.notices() ?: return@synchronized record(LabStep.ERROR, 0, 0)
            notices.forEach { notice ->
                var state = finish(notice.id)
                if (state == PictureState.WAITING && isExpired(notice)) state = PictureState.EXPIRED
                record(LabStep.RECOVERED, notice.id, state.ordinal.toLong())
                if (fetch && (state == PictureState.WAITING || state == PictureState.FAILED)) fetch(notice)
            }
            // What was started for a notice that is no longer there.
            val present = notices.map(::keyOf).toSet()
            operations().filterNot { it.key in present }.forEach {
                record(LabStep.RECOVERED, it.notice.id, orphan(it).ordinal.toLong())
            }
        }

    fun finish(noticeId: Long): PictureState =
        synchronized(lock) {
            val notices = store.notices() ?: return@synchronized PictureState.LOOKUP_FAILED
            val notice = notices.firstOrNull { it.id == noticeId }
            if (notice == null) {
                val left = operations().filter { it.notice.id == noticeId }
                return@synchronized left.map(::orphan).lastOrNull() ?: PictureState.GONE
            }
            val operation = load(keyOf(notice)) ?: return@synchronized PictureState.WAITING
            // A notice may get its sender after its first fetch was asked.
            if (operation.notice.sender == null && notice.sender != null) {
                operation.notice = operation.notice.copy(sender = notice.sender)
                save(operation)
            }
            complete(operation, notice)
        }

    /**
     * The notice is gone. A message not yet confirmed is still written from a whole file, and a
     * half row removed. A confirmed one is told of and acknowledged if that had not happened, and
     * is never written again: it may have been deleted since.
     */
    @Suppress("ReturnCount")
    private fun orphan(operation: Operation): PictureState {
        if (!operation.committed) return complete(operation, null)
        val rows = store.messages(operation.writeId) ?: return PictureState.LOOKUP_FAILED
        val row = rows.firstOrNull { it.box == BOX_INBOX }
        if (row != null) announce(operation, row.id)
        retire(operation, row?.let { fetched(operation) })
        return PictureState.READY
    }

    private fun announce(
        operation: Operation,
        row: Long,
    ) {
        if (operation.alerted) return
        alerts.received(row, operation.notice.dateSeconds)
        record(LabStep.ALERTED, row, 0)
        operation.alerted = true
        save(operation)
    }

    /** What is left once the notice is gone: its alert, the server's answer and the files. */
    private fun retire(
        operation: Operation,
        message: Retrieved?,
    ) {
        alerts.remove(operation.notice.id, operation.notice.dateSeconds)
        message?.let { acknowledge(operation, it) }
        delete(operation)
    }

    @Suppress("ReturnCount")
    private fun complete(
        operation: Operation,
        notice: StoredNotice?,
    ): PictureState {
        var rows = emptyList<StoredMessage>()
        if (operation.writeId.isNotEmpty()) {
            rows = store.messages(operation.writeId) ?: return PictureState.LOOKUP_FAILED
        }
        rows.firstOrNull { it.box == BOX_INBOX }?.let { return conclude(operation, notice, it.id) }
        val cleared = rows.all { store.deleteHidden(it.id, operation.writeId) }
        val message = fetched(operation) ?: return PictureState.WAITING
        if (!cleared) return PictureState.FAILED
        flags.reached(KillPoint.AFTER_FETCH)
        return write(operation, notice, message)
    }

    @Suppress("ReturnCount")
    private fun write(
        operation: Operation,
        notice: StoredNotice?,
        message: Retrieved,
    ): PictureState {
        val from = operation.notice
        // Saved before the first row, so that a row with this id is always known to be ours.
        operation.writeId = "lab-" + UUID.randomUUID()
        // Said of a row that is gone: this one is neither confirmed nor told of.
        operation.committed = false
        operation.alerted = false
        save(operation)
        val row = store.insertHidden(message, operation.writeId, from)
        if (row <= 0) return failed(from.id)
        val whole = fill(row, message, from) && store.holds(row, message, from.sender)
        if (!whole || !store.commit(row, operation.writeId)) {
            store.deleteHidden(row, operation.writeId)
            return failed(from.id)
        }
        record(LabStep.WRITTEN, row, from.id)
        return conclude(operation, notice, row)
    }

    private fun failed(noticeId: Long): PictureState {
        record(LabStep.ERROR, noticeId, PictureState.FAILED.ordinal.toLong())
        return PictureState.FAILED
    }

    private fun fill(
        row: Long,
        message: Retrieved,
        notice: StoredNotice,
    ): Boolean {
        val addresses = addressesOf(message, notice.sender)
        if (!addresses.all { (number, type) -> store.addAddress(row, type, number) }) return false
        return message.parts.withIndex().all { (index, part) ->
            if (index > 0) flags.reached(KillPoint.BETWEEN_PARTS)
            store.addPart(row, index, part)
        }
    }

    /** The notice goes only when the message reads back as the fetched file. */
    @Suppress("ReturnCount")
    private fun conclude(
        operation: Operation,
        notice: StoredNotice?,
        row: Long,
    ): PictureState {
        val from = operation.notice
        val message = fetched(operation)
        if (message == null || !store.holds(row, message, from.sender)) return failed(from.id)
        operation.committed = true
        save(operation)
        // Before the notice goes, so that a kill cannot leave a message nobody was told of.
        announce(operation, row)
        flags.reached(KillPoint.BEFORE_NOTICE_REMOVED)
        if (notice != null && !store.deleteNotice(notice)) return failed(from.id)
        retire(operation, message)
        return PictureState.READY
    }

    /**
     * OMA's answer to the server: m-notifyresp-ind for a message fetched at once, m-acknowledge-ind
     * for one fetched later. Marked before it is sent and never sent again, so a kill in between
     * means the server is not told.
     */
    private fun acknowledge(
        operation: Operation,
        message: Retrieved,
    ) {
        if (operation.acknowledged) return
        operation.acknowledged = true
        save(operation)
        val deferred = operation.attempt > 1
        val own = operation.notice.transactionId
        val transactionId = if (deferred) message.transactionId ?: own else own
        runCatching {
            val bytes = writeAcknowledgement(transactionId, deferred)
            val notice = operation.notice
            transport.acknowledge(notice.id, notice.contentLocation, bytes, notice.subId)
        }.onFailure {
            if (it is LabCrash) throw it
            record(LabStep.ERROR, operation.notice.id, 0)
        }
    }

    private fun alertWaiting(
        id: Long,
        dateSeconds: Long,
    ) {
        flags.reached(KillPoint.BEFORE_ALERT)
        alerts.waiting(id, dateSeconds)
        record(LabStep.ALERTED, id, 0)
        flags.reached(KillPoint.AFTER_ALERT)
        store.markSeen(id)
        record(LabStep.SEEN_SET, id, 0)
    }

    private fun fetch(notice: StoredNotice) {
        if (isExpired(notice)) return
        val operation = load(keyOf(notice)) ?: Operation(notice)
        operation.attempt++
        save(operation)
        val file = file(operation, operation.attempt)
        // Android does not always empty a file it writes into.
        file.delete()
        record(LabStep.FETCH_ASKED, notice.id, operation.attempt.toLong())
        runCatching { transport.download(notice.id, operation.attempt, notice.contentLocation, file, notice.subId) }
            // Only a fetch Android took is "asked".
            .onSuccess { flags.reached(KillPoint.AFTER_FETCH_ASKED) }
            .onFailure {
                if (it is LabCrash) throw it
                record(LabStep.ERROR, notice.id, 0)
            }
    }

    private fun isExpired(notice: StoredNotice) = notice.expiresAt in 1..<now()

    /** The same transaction id and address from the same sender, on a notice that has not expired. */
    private fun repeatOf(
        notice: Notice,
        subId: Int,
    ): StoredNotice? =
        store.notices()?.firstOrNull {
            it.transactionId == notice.transactionId &&
                it.contentLocation == notice.contentLocation &&
                (it.sender == null || it.sender == notice.from) &&
                it.subId == subId &&
                !isExpired(it)
        }

    private fun find(id: Long) = store.notices()?.firstOrNull { it.id == id }

    private fun sameColumns(
        saved: StoredNotice?,
        notice: Notice,
        subId: Int,
        nowSeconds: Long,
    ): Long {
        if (saved == null) return 0
        var same = 0L
        if (saved.transactionId == notice.transactionId) same = same or SAME_TRANSACTION
        if (saved.contentLocation == notice.contentLocation) same = same or SAME_LOCATION
        if (saved.subId == subId) same = same or SAME_SIM
        if (saved.expiresAt == notice.expiresAt(nowSeconds)) same = same or SAME_EXPIRY
        if (saved.size == notice.size) same = same or SAME_SIZE
        return same
    }

    /** Keeps the bytes as they arrived. */
    private fun hold(
        bytes: ByteArray,
        why: Long,
    ) {
        val name = "held-" + UUID.randomUUID()
        replace(File(directory, "$name.bin"), bytes)
        record(LabStep.HELD, 0, why)
        alerts.unreadable()
    }

    private fun file(
        operation: Operation,
        attempt: Int,
    ) = File(directory, "${operation.key}-$attempt.pdu")

    private fun files(operation: Operation) =
        directory.listFiles { file -> file.name.startsWith("${operation.key}-") }.orEmpty()

    /** The whole message among the files of an operation, if any attempt left one. */
    private fun fetched(operation: Operation): Retrieved? =
        files(operation)
            .filter { it.name.endsWith(".pdu") && it.length() <= MAX_FILE }
            .firstNotNullOfOrNull { readRetrieved(it.readBytes()) }

    private fun load(key: String): Operation? = File(directory, "$key.op").takeIf { it.exists() }?.let(::readOperation)

    private fun operations(): List<Operation> =
        directory.listFiles { file -> file.name.endsWith(".op") }.orEmpty().map(::readOperation)

    private fun save(operation: Operation) = replace(File(directory, "${operation.key}.op"), operation.bytes())

    /** Whole or not at all: written beside, forced to disk and renamed over. */
    private fun replace(
        file: File,
        bytes: ByteArray,
    ) {
        directory.mkdirs()
        val temporary = File(file.path + ".tmp")
        FileOutputStream(temporary).use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    private fun delete(operation: Operation) {
        files(operation).forEach {
            transport.release(it)
            it.delete()
        }
        // Last, so that until then the files are known to belong to a written message.
        File(directory, "${operation.key}.op").delete()
    }

    private fun record(
        step: LabStep,
        id: Long,
        value: Long,
    ) = log.add(LabArea.MMS, step, id, value)

    private companion object {
        /** One step at a time in the process: an answer and a command must not write twice. */
        val lock = Any()
    }
}

internal fun nowSeconds() = System.currentTimeMillis() / MILLIS
