// The phone, the process on it now and the model, and how Android hands each thing to the app.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.StoredSummaryFile
import com.itoolverse.sabsorted.messaging.receive.HeldFile
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.SecondChance
import com.itoolverse.sabsorted.messaging.receive.StartReason
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import com.itoolverse.sabsorted.messaging.send.Killed
import java.io.Closeable
import java.io.File
import java.nio.file.Files

/** A law that was broken. */
internal class Fault(
    val law: String,
    text: String,
) : Exception(text)

internal class World(
    val seed: Int,
    isLong: Boolean = false,
) : Closeable {
    private val folder: File = Files.createTempDirectory("whole").toFile()
    val phone = Phone(folder)
    val model = Model()
    val long: LongModel?
    var process = Process(phone)
        private set

    /** What happened, for the report of a failure. */
    val trace = StringBuilder()

    init {
        // One tray in three is small enough to fill up.
        phone.android.limit = if (seed % 3 == 0) 10 else 50
        if (isLong) phone.long = LongPhone(phone)
        process = newProcess(first = true)
        long = phone.long?.let { LongModel(this, it) }
    }

    private fun newProcess(first: Boolean = false): Process {
        if (!first) process.close()
        phone.dieAt = Int.MAX_VALUE
        // A process does not start in the millisecond the last one ended in.
        phone.passes(1_000)
        return Process(phone)
    }

    fun restart() {
        process = newProcess()
        // Android starts the app's process with this, and the long work goes on from there.
        if (long != null) entry { launch { start.run(StartReason.PROCESS) } }
    }

    fun note(text: String) {
        trace.appendLine(text)
    }

    /** Android calls into the app. False when the process ended during it. */
    fun entry(call: Process.() -> Unit): Boolean {
        try {
            process.call()
            process.pump()
        } catch (ignored: Killed) {
            // The process is gone.
        }
        return !phone.isDead
    }

    /** As [entry], for work on the application's scope. True when it ran to its end. */
    fun background(work: suspend Process.() -> Unit): Boolean {
        var isDone = false
        val lived =
            entry {
                launch {
                    work()
                    isDone = true
                }
            }
        return lived && isDone
    }

    fun deliver(sms: Arrived): Boolean =
        entry {
            val hand = receive.inHand.take()
            receiver.deliver(incoming(sms.sender, sms.sentAt, sms.parts), hand)
        }

    fun announce(sms: Arrived): Boolean =
        entry {
            val second = SecondChance(receive, receiver) { phone.role }
            second.announced(incoming(sms.sender, sms.sentAt, sms.parts), receive.inHand.take())
        }

    /** Each posting that is listed now, with its tag. */
    fun listed(): List<Pair<String, Posting>> =
        phone.android.tags
            .sorted()
            .mapNotNull { tag -> phone.android.posting(tag)?.let { tag to it } }

    fun look() {
        val state = StoredSummaryFile(File(folder, "alert_summary")).read()
        // ALERT-7, DATA-16: a fifth of the places stays free, and the summary's: with fewer taken the tray is not full.
        val isFull = phone.android.taken >= phone.android.limit - phone.android.limit / 5 - 1
        state.counted.forEach {
            model.counted += it.tag
            if (isFull) model.countedFull += it.tag
        }
        heldFiles().forEach { file ->
            val body = (file.message as? HeldMessage.Sms)?.sms?.body
            model.sms.filter { it.body == body }.forEach { it.heldTags += "HELD:${file.id}" }
        }
        model.notices.forEach { noticed ->
            noticeRows(noticed.transactionId).forEach {
                noticed.tags += "MMS:${it.number("_id")}:${it.number("date")!! * 1_000}"
            }
            heldFiles().filter { noticed.isIn(it) }.forEach { noticed.tags += "HELD:${it.id}" }
        }
    }

    fun noticeRows(transactionId: String) =
        phone.tables.query("SELECT _id, date FROM pdu WHERE tr_id=? AND m_type=130", listOf(transactionId))

    fun heldFiles() =
        StoredHeldFiles(File(folder, "incoming_hold"), ReserveFile(File(folder, "spare"), 16), 7, phone.files).list()

    override fun close() {
        process.close()
        folder.deleteRecursively()
    }
}

internal fun Noticed.isIn(file: HeldFile) = (file.message as? HeldMessage.Notice)?.bytes?.contentEquals(bytes) == true
