// Puts the records of a file together into messages: a picture message is whole once its last chunk has come.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.MAX_ATTACHMENT_BYTES
import com.itoolverse.sabsorted.data.identity.OWN_ADDRESS_TOKEN
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.model.isIncoming
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale

private const val MILLIS_IN_SECOND = 1_000L

/** Told of a picture message as it comes, so that its bytes need not be held. */
internal interface PartsTaker {
    suspend fun start(record: BackupRecord.Mms) = Unit

    /** [bytes] of [part], which is not kept as text. [isLast] with its last ones. */
    suspend fun bytes(
        part: FilePart,
        bytes: ByteArray,
        isLast: Boolean,
    ) = Unit

    suspend fun message(message: FileMessage)
}

private class Gathered(
    val part: FilePart,
) {
    var left = part.size ?: 0
    val digest = MessageDigest.getInstance("SHA-256")
    var length = 0L
    val text = if (isTextual(part.type)) ByteArrayOutputStream() else null
}

/** The message of [record] without its parts' content: what its row and addresses are made of. */
internal fun headerOf(
    record: BackupRecord.Mms,
    parts: List<StoredPart> = emptyList(),
): StoredMessage =
    StoredMessage(
        ref = MessageRef(MessageKind.MMS, 0),
        box = boxOf(record.box),
        parties =
            record.addresses.mapNotNull { one ->
                val role = PartyRole.entries.firstOrNull { it.name.equals(one.role, ignoreCase = true) }
                val isOwnMark = one.address.equals(OWN_ADDRESS_TOKEN, ignoreCase = true)
                if (role == null || isOwnMark) null else Party(role, one.address)
            },
        body = "",
        dateMs = wholeSeconds(record.date),
        dateSentMs = record.dateSent?.let(::wholeSeconds),
        isRead = record.read,
        subId = null,
        threadId = null,
        subject = record.subject?.takeIf { it.isNotEmpty() },
        parts = parts,
    )

// Android keeps the time of a picture message in whole seconds.
private fun wholeSeconds(ms: Long) = Math.floorDiv(ms, MILLIS_IN_SECOND) * MILLIS_IN_SECOND

/** Feed it every record, in the order of the file. */
internal class Assembler(
    private val taker: PartsTaker,
) {
    private var pending: BackupRecord.Mms? = null
    private val gathered = LinkedHashMap<Int, Gathered>()

    suspend fun take(record: BackupRecord) {
        when (record) {
            is BackupRecord.Sms -> {
                drop()
                taker.message(FileMessage(record, smsOf(record)))
            }

            is BackupRecord.Mms -> {
                drop()
                pending = record
                record.parts
                    .filter { !it.leftOut && it.text == null && (it.size ?: 0) > 0 }
                    .forEach { gathered[it.index] = Gathered(it) }
                taker.start(record)
                finishWhenWhole()
            }

            is BackupRecord.Chunk -> {
                chunk(record)
            }

            else -> {
                drop()
            }
        }
    }

    // A message that something else follows before its last chunk was cut, and is not one.
    private fun drop() {
        pending = null
        gathered.clear()
    }

    private suspend fun chunk(chunk: BackupRecord.Chunk) {
        val record = pending?.takeIf { it.n == chunk.n } ?: return
        val part = gathered[chunk.part]?.takeIf { it.left > 0 } ?: return
        part.left -= chunk.bytes.size
        part.length += chunk.bytes.size
        part.digest.update(chunk.bytes)
        // A message's texts are held whole; no more than one attachment may take.
        if (part.text != null && textSize() + chunk.bytes.size > MAX_ATTACHMENT_BYTES) {
            throw BackupFileException(FileProblem.OVER_LIMIT)
        }
        if (part.text != null) part.text.write(chunk.bytes) else taker.bytes(part.part, chunk.bytes, part.left <= 0)
        if (record === pending) finishWhenWhole()
    }

    private fun textSize() = gathered.values.sumOf { it.text?.size()?.toLong() ?: 0 }

    private suspend fun finishWhenWhole() {
        val record = pending ?: return
        if (gathered.values.any { it.left > 0 }) return
        val message = FileMessage(record, mmsOf(record))
        drop()
        taker.message(message)
    }

    private fun mmsOf(record: BackupRecord.Mms): StoredMessage =
        headerOf(
            record,
            record.parts
                .filterNot { it.leftOut }
                .sortedBy { it.index }
                .map(::partOf),
        )

    private fun partOf(part: FilePart): StoredPart {
        val chunks = gathered[part.index]
        if (isTextual(part.type)) {
            val text = chunks?.text?.toString(Charsets.UTF_8.name()) ?: part.text.orEmpty()
            return StoredPart(part.index, part.type, text, text.toByteArray().size.toLong(), null)
        }
        val inline = part.text?.toByteArray()
        val digest = chunks?.digest ?: MessageDigest.getInstance("SHA-256").apply { inline?.let(::update) }
        val length = chunks?.length ?: inline?.size?.toLong() ?: 0
        val sha = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        return StoredPart(part.index, part.type, null, length, sha)
    }

    private fun smsOf(record: BackupRecord.Sms): StoredMessage {
        val box = boxOf(record.box)
        val role = if (box.isIncoming) PartyRole.FROM else PartyRole.TO
        return StoredMessage(
            ref = MessageRef(MessageKind.SMS, 0),
            box = box,
            parties = listOfNotNull(record.address?.let { Party(role, it) }),
            body = record.body,
            dateMs = record.date,
            dateSentMs = record.dateSent,
            isRead = record.read,
            subId = null,
            threadId = null,
        )
    }
}
