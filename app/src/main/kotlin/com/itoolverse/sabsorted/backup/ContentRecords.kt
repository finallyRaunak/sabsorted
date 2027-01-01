// A stored message as the record of a backup file, with what is left out of it.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileParty
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.backup.file.MAX_ATTACHMENT_BYTES
import com.itoolverse.sabsorted.backup.file.MAX_CONTENT_PARTS
import com.itoolverse.sabsorted.backup.file.MAX_LEFT_OUT_PARTS
import com.itoolverse.sabsorted.backup.restore.isTextual
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.store.ContentPart
import com.itoolverse.sabsorted.data.store.ContentStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

private const val BUFFER_BYTES = 64 * 1024

// Texts beyond this go in chunks. Escaped as JSON, and beside the longest list of names, the record then stays
// within what a reader takes.
private const val INLINE_TEXT_BYTES = 256 * 1024
private const val MAX_NAME = 255
private const val REPLACEMENT = '\uFFFD'

internal class ContentRecords(
    private val content: ContentStore,
    private val unsent: UnsentStates,
    private val ownNumbers: OwnNumbers,
    private val spool: File,
) {
    private val sims = SimPlaces(content)

    /** [rows] are the parts of a picture message, in the order of its own. */
    suspend fun of(
        n: Int,
        message: StoredMessage,
        rows: List<ContentPart>,
    ): Prepared =
        if (message.ref.kind == MessageKind.SMS) {
            Prepared(sms(n, message), isTooLong = isTooLongForARow(message.body))
        } else {
            mms(n, message, rows)
        }

    private suspend fun sms(
        n: Int,
        message: StoredMessage,
    ): BackupRecord.Sms {
        val sim = sims.of(message)
        return BackupRecord.Sms(
            n = n,
            address = message.parties.firstOrNull()?.address,
            body = message.body,
            date = message.dateMs,
            dateSent = message.dateSentMs,
            box = boxOf(message.box),
            read = message.isRead,
            simSlot = sim?.slot,
            simLabel = sim?.label,
            sendState = stateOf(message),
        )
    }

    private suspend fun mms(
        n: Int,
        message: StoredMessage,
        rows: List<ContentPart>,
    ): Prepared {
        val parts = Parts()
        message.parts.zip(rows).forEach { (part, row) -> parts.add(part, row) }
        val sim = sims.of(message)
        // Only a message that the file does not hold as it is carries its prints: the others give them again
        // when read.
        val isCut = parts.leftOut > 0 || parts.isAltered
        val whole = if (isCut) printsOf(message, ownNumbers) else null
        val record =
            BackupRecord.Mms(
                n = n,
                addresses = message.parties.map { FileParty(it.role.name.lowercase(Locale.ROOT), it.address) },
                date = message.dateMs,
                dateSent = message.dateSentMs,
                box = boxOf(message.box),
                read = message.isRead,
                subject = message.subject,
                parts = parts.entries,
                simSlot = sim?.slot,
                simLabel = sim?.label,
                sendState = stateOf(message),
                moreLeftOut = parts.more.takeIf { it > 0 },
                contentPrint = if (isCut) exactPrintOf(message.with(parts.kept), ownNumbers) else null,
                fingerprint = whole?.fingerprint,
                exactPrint = whole?.exact,
            )
        return Prepared(record, parts.bytes, parts.leftOut, parts.isTooLong)
    }

    private suspend fun stateOf(message: StoredMessage): FileSendState? =
        if (boxOf(message.box) == FileBox.FAILED) unsent.of(message, ownNumbers) else null

    private inner class Parts {
        val entries = mutableListOf<FilePart>()
        val bytes = mutableListOf<ContentBytes>()

        /** The parts as the file holds them. */
        val kept = mutableListOf<StoredPart>()
        var more = 0

        /** A text the file holds with a character replaced. */
        var isAltered = false

        /** A text the file holds and a restore cannot add. */
        var isTooLong = false
            private set
        private var listedOut = 0
        private var inline = INLINE_TEXT_BYTES
        private var textRoom = MOST_MESSAGE_TEXT_BYTES
        val leftOut get() = listedOut + more

        fun add(
            part: StoredPart,
            row: ContentPart,
        ) {
            val name = row.name?.take(MAX_NAME)
            val text = part.text
            when {
                text == null && part.sha256 == null -> leave(part, name, isUnreadable = true)
                part.byteLength > MAX_ATTACHMENT_BYTES || kept.size >= MAX_CONTENT_PARTS -> leave(part, name)
                text != null -> addText(part, name, text)
                else -> addFile(part, name, row)
            }
        }

        private fun leave(
            part: StoredPart,
            name: String?,
            isUnreadable: Boolean = false,
        ) {
            if (listedOut == MAX_LEFT_OUT_PARTS) {
                more++
                return
            }
            listedOut++
            val size = part.byteLength
            entries +=
                FilePart(part.index, part.contentType, name, size = size, leftOut = true, unreadable = isUnreadable)
        }

        private fun addText(
            part: StoredPart,
            name: String?,
            text: String,
        ) {
            var encoded = text.toByteArray()
            val isLong = isTextual(part.contentType) && isTooLongForARow(text)
            if (encoded.size <= inline) {
                // Half of a character pair is kept here, as the record's writer escapes it.
                inline -= encoded.size
                isTooLong = isTooLong || isLong
                kept += part
                entries += FilePart(part.index, part.contentType, name, text = text.ifEmpty { null })
                return
            }
            // A chunk holds bytes, which cannot hold half of a pair: the replacement character stands for it.
            val whole = withoutHalves(text)
            if (whole != text) encoded = whole.toByteArray()
            if (!takesChunks(part.contentType, encoded.size.toLong())) {
                leave(part, name)
                return
            }
            isTooLong = isTooLong || isLong
            if (whole != text) {
                isAltered = true
                kept += StoredPart(part.index, part.contentType, whole, encoded.size.toLong(), null)
            } else {
                kept += part
            }
            entries += FilePart(part.index, part.contentType, name, size = encoded.size.toLong())
            bytes += ContentBytes(part.index, encoded.size.toLong()) { encoded.inputStream() }
        }

        // A restore holds the chunked texts of one message at once. False for a text it has no room for.
        private fun takesChunks(
            type: String,
            size: Long,
        ): Boolean {
            val isHeld = isTextual(type)
            val fits = !isHeld || size <= textRoom
            if (fits && isHeld) textRoom -= size
            return fits
        }

        private fun addFile(
            part: StoredPart,
            name: String?,
            row: ContentPart,
        ) {
            if (!takesChunks(part.contentType, part.byteLength)) {
                leave(part, name)
                return
            }
            val file = File(spool, "part-${part.index}")
            if (!isCopied(part, row, file) && !isCopied(part, row, file)) {
                file.delete()
                leave(part, name, isUnreadable = true)
                return
            }
            // Only one of more bytes than that can be of more characters: a restore reads it as text.
            if (isTextual(part.contentType) && part.byteLength > MOST_BODY_CHARS) {
                isTooLong = isTooLong || isTooLongForARow(file.readText())
            }
            kept += part
            entries += FilePart(part.index, part.contentType, name, size = part.byteLength)
            bytes += ContentBytes(part.index, part.byteLength) { file.inputStream() }
        }

        // The same bytes as were read for the message's prints, or a restore would take it for another one.
        private fun isCopied(
            part: StoredPart,
            row: ContentPart,
            file: File,
        ) = setAside(row, file) == part.byteLength to part.sha256
    }

    /** The bytes of [row] copied to [file]: their length and SHA-256, or null when the store cannot give them all. */
    private fun setAside(
        row: ContentPart,
        file: File,
    ): Pair<Long, String>? {
        val source = fromStore { content.open(row) } ?: return null
        return try {
            ownDisk { spool.mkdirs() }
            ownDisk { file.outputStream() }.use { out -> copy(source, out) }
        } finally {
            // Closing a part that has failed may fail too, which changes nothing.
            fromStore { source.close() }
        }
    }

    // Stops a little over the limit: a longer part is left out whatever its length.
    private fun copy(
        source: InputStream,
        out: OutputStream,
    ): Pair<Long, String>? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var size = 0L
        var count = fromStore { source.read(buffer) }
        while (count != null && count >= 0 && size <= MAX_ATTACHMENT_BYTES) {
            val given = count
            ownDisk { out.write(buffer, 0, given) }
            digest.update(buffer, 0, given)
            size += given
            count = fromStore { source.read(buffer) }
        }
        return count?.let { size to digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) } }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message may name a file of the message.
    private fun <T> fromStore(read: () -> T): T? =
        try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreadable: Exception) {
            null
        }

    @Suppress("SwallowedException") // Its message names a file.
    private fun <T> ownDisk(write: () -> T): T =
        try {
            write()
        } catch (full: IOException) {
            throw ContentEnded(ContentEnd.NoSpace)
        }
}

private fun withoutHalves(text: String): String {
    val out = StringBuilder(text)
    var at = 0
    while (at < text.length) {
        val isPair = text[at].isHighSurrogate() && text.getOrNull(at + 1)?.isLowSurrogate() == true
        if (!isPair && text[at].isSurrogate()) out.setCharAt(at, REPLACEMENT)
        at += if (isPair) 2 else 1
    }
    return out.toString()
}

private fun boxOf(box: MessageBox): FileBox =
    when (box) {
        MessageBox.INBOX, MessageBox.UNKNOWN -> FileBox.INBOX

        MessageBox.SENT -> FileBox.SENT

        // A message still on its way is written as not sent, so that no restore ever sends it.
        MessageBox.OUTBOX, MessageBox.QUEUED, MessageBox.FAILED, MessageBox.DRAFT -> FileBox.FAILED
    }

private fun StoredMessage.with(parts: List<StoredPart>) =
    StoredMessage(ref, box, this.parties, body, dateMs, dateSentMs, isRead, subId, threadId, subject, parts, notice)
