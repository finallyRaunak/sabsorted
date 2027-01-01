// What one message element becomes: a record, or a reason to pass it over.

package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileParty
import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.data.identity.LAYOUT_TYPE

private const val NOTHING = "null"
private const val OTHER_SERVICE = "rcs.google.com"
private const val INBOX_BOX = 1
private const val SENT_BOX = 2
private const val DRAFT_BOX = 3
private const val OUTBOX_BOX = 4
private const val FAILED_BOX = 5
private const val QUEUED_BOX = 6
private val REPORTS = setOf("134", "135", "136")
private val ROLES = mapOf("137" to "from", "151" to "to", "130" to "cc", "129" to "bcc")

/** The value, unless it is missing or is the word other tools write for nothing. */
internal fun Map<String, XmlValue>.text(name: String): String? =
    get(name)?.takeUnless { it.plain && it.text == NOTHING }?.let { asXmlKeeps(it.text) }

private fun Map<String, XmlValue>.filled(name: String): String? = text(name)?.takeIf { it.isNotEmpty() }

internal fun Map<String, XmlValue>.time(name: String): Long? = text(name)?.toLongOrNull()?.takeIf { it > 0 }

private fun Map<String, XmlValue>.isRead() = text("read") == "1"

private fun String.isOtherService() = endsWith(OTHER_SERVICE, ignoreCase = true)

/** Some tools write an empty data beside a text. The text is the content then. */
private fun Data.unlessEmptyBeside(text: String?) =
    takeUnless { it is Data.Good && it.size == 0L && text != null } ?: Data.Absent

/** Where a part's bytes wait in the temporary file. */
internal class Blob(
    val part: Int,
    val offset: Long,
    val size: Long,
)

internal sealed interface Built {
    class Skip(
        val reason: SkipReason,
    ) : Built

    class Message(
        val record: BackupRecord.OfMessage,
        val blobs: List<Blob>,
    ) : Built
}

// Android reads the parts of a message by their number, and a file need not have them in that order. The bytes
// follow their message in the order of the parts.
private fun sortByNumber(
    parts: MutableList<FilePart>,
    numbers: List<Long>,
    blobs: MutableList<Blob>,
) {
    val order = inXmlOrder(parts.indices.toList()) { numbers[it] }
    val placeOf = IntArray(parts.size)
    order.forEachIndexed { place, was -> placeOf[was] = place }
    val sorted = order.map { parts[it].at(placeOf[it]) }
    val moved = blobs.map { Blob(placeOf[it.part], it.offset, it.size) }.sortedBy { it.part }
    parts.clear()
    parts += sorted
    blobs.clear()
    blobs += moved
}

// A part with no number counts as 0, as in Android's store. A layout with none stays where it is in the file.
private fun numberOf(
    values: Map<String, XmlValue>,
    type: String,
    place: Int,
): Long = values.text("seq")?.toLongOrNull() ?: if (type == LAYOUT_TYPE) place.toLong() else 0

private fun FilePart.at(place: Int) = FilePart(place, type, name, text, size, leftOut, unreadable)

/** An `sms` or `mms` element while its children are read. */
internal class MessageDraft(
    private val isMms: Boolean,
    private val tag: XmlEvent.Start,
    private val limits: XmlLimits,
) {
    private val parts = ArrayList<FilePart>()
    private val blobs = ArrayList<Blob>()

    /** The number each of [parts] gives for its place. One that gives none counts as 0, as in Android's store. */
    private val numbers = ArrayList<Long>()
    private val addresses = ArrayList<FileParty>()
    private var kept = 0
    private var overLimit = false
    private var badData = false
    private var otherService = false
    private var leftOut = 0
    private var moreLeftOut = 0

    /** The data of the part that is being read. */
    var data: Base64Sink? = null

    val takesContent get() = !overLimit && !badData && parts.size - leftOut < limits.partsWithContent

    init {
        count(tag)
    }

    private fun count(element: XmlEvent.Start) {
        kept += element.kept
        if (element.cut || kept > limits.keptChars) overLimit = true
    }

    fun address(element: XmlEvent.Start) {
        count(element)
        val address = element.attributes.filled("address") ?: return
        if (address.isOtherService()) otherService = true
        val role = ROLES[element.attributes.text("type")] ?: return
        if (addresses.size >= limits.addresses) overLimit = true
        if (!overLimit) addresses += FileParty(role, address)
    }

    fun part(element: XmlEvent.Start) {
        count(element)
        val sunk = data?.result() ?: Data.Absent
        data = null
        if (overLimit) return
        val values = element.attributes
        val type = values.filled("ct") ?: "application/octet-stream"
        val name = values.filled("cl") ?: values.filled("name")
        val index = parts.size
        val decoded = sunk.unlessEmptyBeside(values.text("text"))
        when (decoded) {
            Data.Bad -> {
                badData = true
            }

            is Data.Good -> {
                if (decoded.fits && takesContent) {
                    parts += FilePart(index, type, name, size = decoded.size)
                    blobs += Blob(index, decoded.offset, decoded.size)
                } else {
                    leaveOut(FilePart(index, type, name, size = decoded.size, leftOut = true))
                }
            }

            Data.Absent -> {
                val text = values.text("text")
                if (text != null && takesContent) {
                    parts += FilePart(index, type, name, text = text)
                } else {
                    val size = text?.toByteArray()?.size?.toLong()
                    leaveOut(FilePart(index, type, name, size = size, leftOut = true))
                }
            }
        }
        if (parts.size > numbers.size) numbers += numberOf(values, type, index)
    }

    private fun leaveOut(part: FilePart) {
        if (leftOut >= limits.partsLeftOut) {
            moreLeftOut++
        } else {
            leftOut++
            parts += part
        }
    }

    fun build(n: Int): Built {
        val values = tag.attributes
        val box = values.text(if (isMms) "msg_box" else "type")?.toIntOrNull()
        val fileBox = fileBox(box)
        val date = values.time("date")
        val reason =
            when {
                overLimit -> SkipReason.OVER_LIMIT
                isNotAMessage() -> SkipReason.NOT_A_MESSAGE
                box == DRAFT_BOX -> SkipReason.DRAFT
                badData || fileBox == null -> SkipReason.UNREADABLE
                date == null -> SkipReason.NO_DATE
                else -> null
            }
        if (reason == null) sortByNumber(parts, numbers, blobs)
        return when {
            reason != null -> Built.Skip(reason)
            isMms -> Built.Message(mms(n, date!!, fileBox!!), blobs)
            else -> Built.Message(sms(n, date!!, fileBox!!), emptyList())
        }
    }

    private fun fileBox(box: Int?): FileBox? =
        when (box) {
            INBOX_BOX -> FileBox.INBOX

            SENT_BOX -> FileBox.SENT

            // Not sent, in one way or another. A picture message has no queued box.
            OUTBOX_BOX, FAILED_BOX -> FileBox.FAILED

            QUEUED_BOX -> FileBox.FAILED.takeUnless { isMms }

            else -> null
        }

    private fun isNotAMessage(): Boolean {
        val values = tag.attributes
        val chat = values.filled("s_chat")
        val listed = values.filled("address")?.split('~').orEmpty()
        val isChat = chat != null && chat != "0"
        val isReport = isMms && values.text("m_type") in REPORTS
        val isElsewhere = otherService || listed.any { it.isOtherService() }
        return isChat || isReport || isElsewhere
    }

    private fun sms(
        n: Int,
        date: Long,
        box: FileBox,
    ) = BackupRecord.Sms(
        n = n,
        address = tag.attributes.filled("address"),
        body = tag.attributes.text("body").orEmpty(),
        date = date,
        dateSent = tag.attributes.time("date_sent"),
        box = box,
        read = tag.attributes.isRead(),
    )

    private fun mms(
        n: Int,
        date: Long,
        box: FileBox,
    ) = BackupRecord.Mms(
        n = n,
        addresses = addresses.ifEmpty { listedAddresses(box) },
        date = date,
        dateSent = tag.attributes.time("date_sent"),
        box = box,
        read = tag.attributes.isRead(),
        subject = tag.attributes.filled("sub"),
        parts = parts,
        moreLeftOut = moreLeftOut.takeIf { it > 0 },
    )

    /** Only for a message with no `addr` entry. Of a received one the first is taken as who sent it. */
    private fun listedAddresses(box: FileBox): List<FileParty> =
        tag.attributes
            .filled("address")
            ?.split('~')
            .orEmpty()
            .filter { it.isNotBlank() && it != NOTHING }
            .take(limits.addresses)
            .mapIndexed { at, address -> FileParty(if (at == 0 && box == FileBox.INBOX) "from" else "to", address) }
}
