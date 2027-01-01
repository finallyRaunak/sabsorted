// Reads the XML of SMS backup tools as the records of a backup, so that an import is a restore.
// The file is a stranger's: docs/data-model.md "XML import and export".

package com.itoolverse.sabsorted.backup.xml

import android.annotation.SuppressLint
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.CharsetDecoder
import java.security.MessageDigest

private const val CHUNK = 64 * 1024
private const val DRAIN = 64 * 1024

// Left free by default, for the messages that arrive while a file is read.
private const val FREE_FLOOR = 100L * 1024 * 1024

// Record types by their number in docs/data-model.md, as the last record counts them.
private const val MANIFEST_TYPE = "1"
private const val SMS_TYPE = "2"
private const val MMS_TYPE = "3"
private const val CHUNK_TYPE = "4"

/** The file itself could not be read. */
private class SourceFailed : RuntimeException()

private inline fun <T> reading(work: () -> T): T =
    try {
        work()
    } catch (_: IOException) {
        throw SourceFailed()
    } catch (_: SecurityException) {
        // Access to the file was taken back.
        throw SourceFailed()
    }

/** Hashes what is read, and keeps a failure of the file apart from every other failure. */
private class Hashed(
    open: () -> InputStream,
) : FilterInputStream(reading(open)) {
    private val digest = MessageDigest.getInstance("SHA-256")

    override fun read(): Int = reading { super.read() }.also { if (it >= 0) digest.update(it.toByte()) }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int = reading { super.read(b, off, len) }.also { if (it > 0) digest.update(b, off, it) }

    override fun available(): Int = reading { super.available() }

    override fun close() {
        try {
            super.close()
        } catch (_: IOException) {
            // Every byte that was wanted has been read and hashed: nothing is lost.
        }
    }

    /** The hash of the whole content, also of what no reader asked for. */
    fun finish(check: () -> Unit): ByteArray {
        val rest = ByteArray(DRAIN)
        while (read(rest, 0, rest.size) >= 0) check()
        return digest.digest()
    }
}

/** Hands records on and counts them by their type. */
private class Given(
    private val take: suspend (BackupRecord) -> Unit,
) {
    val counts = HashMap<String, Int>()

    suspend fun give(
        type: String,
        record: BackupRecord,
    ) {
        counts.merge(type, 1, Int::plus)
        take(record)
    }

    /** A message, and then its chunks. */
    suspend fun message(
        message: Built.Message,
        held: Scratch,
        check: () -> Unit,
    ) {
        val record = message.record
        give(if (record is BackupRecord.Sms) SMS_TYPE else MMS_TYPE, record)
        for (blob in message.blobs) {
            var done = 0L
            var number = 0
            while (done < blob.size) {
                check()
                val size = minOf(blob.size - done, CHUNK.toLong()).toInt()
                give(CHUNK_TYPE, BackupRecord.Chunk(record.n, blob.part, number++, held.read(blob.offset + done, size)))
                done += size
            }
        }
    }
}

// Room that Android could only make by clearing caches is not counted on: an import waits rather than fill the phone.
@SuppressLint("UsableSpace")
class XmlSource(
    private val open: () -> InputStream,
    private val scratch: File,
    private val limits: XmlLimits = XmlLimits(),
    /** Whether so many more bytes may be written to [scratch]. */
    private val room: (Long) -> Boolean = { scratch.usableSpace - it >= FREE_FLOOR },
    private val decoder: () -> CharsetDecoder = Charsets.UTF_8::newDecoder,
) : RecordSource {
    private var known: ByteArray? = null

    /** Reads the whole file when no reading has done so yet. */
    override val id: ByteArray
        get() = known ?: translating { Hashed(open).use { it.finish {} } }.also { known = it }

    override suspend fun each(take: suspend (BackupRecord) -> Unit): ReadEnd {
        val context = currentCoroutineContext()
        val check = { context.ensureActive() }
        return translating {
            Hashed(open).use { input ->
                Scratch(scratch, room).use { held -> Reading(input, held, check, take).run() }
            }
        }
    }

    private inline fun <T> translating(work: () -> T): T =
        try {
            work()
        } catch (_: SourceFailed) {
            throw BackupFileException(FileProblem.UNREADABLE)
        } catch (_: ScratchFull) {
            throw BackupFileException(FileProblem.NO_ROOM)
        } catch (_: ScratchFailed) {
            throw BackupFileException(FileProblem.UNREADABLE)
        } catch (_: XmlRefused) {
            throw BackupFileException(FileProblem.NOT_A_BACKUP)
        } catch (_: XmlOverLimit) {
            throw BackupFileException(FileProblem.OVER_LIMIT)
        }

    /** One pass over the file. */
    private inner class Reading(
        private val input: Hashed,
        private val held: Scratch,
        private val check: () -> Unit,
        private val take: suspend (BackupRecord) -> Unit,
    ) {
        private val given = Given(take)
        private val path = ArrayList<String>()
        private var draft: MessageDraft? = null
        private var messages = 0
        private val skipped = HashMap<SkipReason, Int>()

        suspend fun run(): ReadEnd {
            val whole =
                try {
                    parse()
                    true
                } catch (_: XmlBroken) {
                    // Before the first element it is no file of this kind, after it a file that is not whole.
                    if (given.counts.isEmpty()) throw BackupFileException(FileProblem.NOT_A_BACKUP)
                    false
                }
            val hash = input.finish(check)
            known?.let { if (!it.contentEquals(hash)) throw BackupFileException(FileProblem.DAMAGED) }
            known = hash
            if (!whole) return ReadEnd.Damaged(messages, skipped)
            take(BackupRecord.End(messages, given.counts))
            return ReadEnd.Complete(messages, skipped)
        }

        private suspend fun parse() {
            val pull = XmlPull(XmlChars(input, check, decoder()), limits, ::sinkFor)
            while (true) {
                when (val event = pull.next() ?: return) {
                    is XmlEvent.Start -> start(event)
                    XmlEvent.End -> end()
                }
            }
        }

        private fun sinkFor(
            element: String,
            attribute: String,
        ): ValueSink? {
            val message = draft?.takeIf { element == "part" && attribute == "data" && isInside("parts") }
            return message?.let {
                val to = held.takeIf { _ -> it.takesContent }
                Base64Sink(to, limits.attachmentBytes).also { sink -> it.data = sink }
            }
        }

        /** Whether the element in hand is an entry of [list] of a message. */
        private fun isInside(list: String) = path.size == PART_DEPTH && path.last() == list

        private suspend fun start(element: XmlEvent.Start) {
            when (path.size) {
                0 -> root(element)
                1 -> message(element)
                PART_DEPTH -> child(element)
            }
            path.add(element.name)
        }

        private suspend fun root(element: XmlEvent.Start) {
            if (element.name != "smses") throw BackupFileException(FileProblem.NOT_A_BACKUP)
            val created = element.attributes.time("backup_date") ?: 0
            given.give(MANIFEST_TYPE, BackupRecord.Manifest(created, "", 0, PRINT_RECIPE))
        }

        private fun message(element: XmlEvent.Start) {
            if (element.name != "sms" && element.name != "mms") return
            held.clear()
            draft = MessageDraft(element.name == "mms", element, limits)
        }

        private fun child(element: XmlEvent.Start) {
            val message = draft ?: return
            if (element.name == "part" && isInside("parts")) message.part(element)
            if (element.name == "addr" && isInside("addrs")) message.address(element)
        }

        private suspend fun end() {
            path.removeAt(path.lastIndex)
            if (path.size != 1) return
            val message = draft ?: return
            draft = null
            check()
            if (messages + skipped.values.sum() >= limits.messages) throw XmlOverLimit()
            when (val built = message.build(messages + 1)) {
                is Built.Skip -> {
                    skipped.merge(built.reason, 1, Int::plus)
                }

                is Built.Message -> {
                    messages++
                    given.message(built, held, check)
                }
            }
        }
    }

    companion object {
        // smses, message, then "parts" or "addrs", then the entry itself.
        private const val PART_DEPTH = 3

        /** Removes temporary files that a process which ended left in [scratch]. Only while no reading runs. */
        fun clearLeftovers(scratch: File) = Scratch.clear(scratch)
    }
}
