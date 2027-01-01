package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.identity.LAYOUT_TYPE
import com.itoolverse.sabsorted.data.identity.OWN_ADDRESS_TOKEN
import com.itoolverse.sabsorted.data.identity.TEXT_TYPE
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DRAIN = 64 * 1024

// Half of what the reader keeps for one message: names and addresses need room too.
private const val TEXT_SHARE = 2
private val ROLE_TYPES = mapOf("from" to "137", "to" to "151", "cc" to "130", "bcc" to "129")

/** The bytes of a part of the message in hand, by its index. Null when the phone can no longer give them. */
fun interface PartBytes {
    fun open(part: Int): InputStream?
}

/** What an export needs of the phone. */
interface ExportContent {
    /** How many messages [messages] is about to give, or null when that cannot be told. */
    suspend fun count(): Int?

    /** Every message, one at a time. False when not all could be read. */
    suspend fun messages(each: suspend (BackupRecord.OfMessage, PartBytes) -> Unit): Boolean
}

enum class ExportProblem {
    UNREADABLE_CONTENT,
    WRITE_FAILED,

    /** The messages on the phone changed while they were written, so the count at the top is wrong. Try again. */
    COUNT_CHANGED,
}

sealed interface ExportEnd {
    /** [changedMessages] held a character XML cannot carry, now replaced. */
    class Done(
        val messages: Int,
        val leftOutParts: Int,
        val changedMessages: Int,
    ) : ExportEnd

    /** What was written is not a whole file, and is to be removed. */
    class Failed(
        val problem: ExportProblem,
    ) : ExportEnd
}

interface XmlExport {
    /**
     * Flushes [out] and does not close it. The caller closes it, and an [ExportEnd.Done] counts only once that
     * worked: a file system may refuse the last bytes only then.
     */
    suspend fun write(out: OutputStream): ExportEnd
}

class XmlExporter(
    private val content: ExportContent,
    private val now: () -> Long,
    private val zone: ZoneId,
    private val limits: XmlLimits = XmlLimits(),
) : XmlExport {
    override suspend fun write(out: OutputStream): ExportEnd =
        try {
            Export(XmlOut(out)).run()
        } catch (_: OutputFailed) {
            ExportEnd.Failed(ExportProblem.WRITE_FAILED)
        } catch (_: IOException) {
            // Writing fails as OutputFailed, so this is the phone's content.
            ExportEnd.Failed(ExportProblem.UNREADABLE_CONTENT)
        } catch (_: SecurityException) {
            ExportEnd.Failed(ExportProblem.UNREADABLE_CONTENT)
        }

    /** One export. */
    private inner class Export(
        private val out: XmlOut,
    ) {
        private val readable = DateTimeFormatter.ofPattern("d MMM yyyy h:mm:ss a", Locale.US).withZone(zone)
        private var messages = 0
        private var leftOut = 0
        private var changed = 0

        /** For the message in hand. */
        private var withContent = 0
        private var textRoom = 0

        suspend fun run(): ExportEnd {
            val told = content.count() ?: return ExportEnd.Failed(ExportProblem.UNREADABLE_CONTENT)
            out.raw("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n<smses")
            out.attribute("count", told.toLong())
            out.attribute("backup_date", now())
            out.raw(">\n")
            val all = content.messages(::message)
            val problem =
                when {
                    !all -> ExportProblem.UNREADABLE_CONTENT
                    messages != told -> ExportProblem.COUNT_CHANGED
                    else -> null
                }
            // The root is closed only for a whole export, so that a part of one never reads as all of it.
            if (problem == null) out.raw("</smses>\n")
            out.flush()
            return problem?.let { ExportEnd.Failed(it) } ?: ExportEnd.Done(messages, leftOut, changed)
        }

        private fun message(
            record: BackupRecord.OfMessage,
            bytes: PartBytes,
        ) {
            out.changed = false
            when (record) {
                is BackupRecord.Sms -> sms(record)
                is BackupRecord.Mms -> mms(record, bytes)
            }
            messages++
            if (out.changed) changed++
        }

        private fun sms(record: BackupRecord.Sms) {
            out.raw("  <sms")
            out.attribute("protocol", "0")
            out.attribute("address", record.address)
            out.attribute("date", record.date)
            out.attribute("type", box(record.box))
            out.attribute("subject", null)
            out.attribute("body", record.body)
            out.attribute("toa", null)
            out.attribute("sc_toa", null)
            out.attribute("service_center", null)
            out.attribute("read", if (record.read) "1" else "0")
            out.attribute("status", "-1")
            out.attribute("date_sent", record.dateSent ?: 0)
            common(record.date)
            out.raw(" />\n")
        }

        private fun common(date: Long) {
            out.attribute("sub_id", "-1")
            out.attribute("readable_date", readable.format(Instant.ofEpochMilli(date)))
        }

        private fun box(box: FileBox) =
            when (box) {
                FileBox.INBOX -> "1"
                FileBox.SENT -> "2"
                FileBox.FAILED -> "5"
            }

        private fun mms(
            record: BackupRecord.Mms,
            bytes: PartBytes,
        ) {
            val others = record.addresses.map { it.address }.filterNot { it == OWN_ADDRESS_TOKEN }
            out.raw("  <mms")
            out.attribute("date", record.date)
            out.attribute("date_sent", record.dateSent ?: 0)
            out.attribute("msg_box", box(record.box))
            out.attribute("read", if (record.read) "1" else "0")
            out.attribute("m_type", if (record.box == FileBox.INBOX) "132" else "128")
            out.attribute("ct_t", "application/vnd.wap.multipart.related")
            out.attribute("sub", record.subject)
            out.attribute("address", others.joinToString("~").ifEmpty { null })
            common(record.date)
            out.raw(">\n    <parts>\n")
            withContent = 0
            textRoom = limits.keptChars / TEXT_SHARE
            record.parts.forEach { part(it, bytes) }
            leftOut += record.moreLeftOut ?: 0
            out.raw("    </parts>\n    <addrs>\n")
            for (party in record.addresses) {
                out.raw("      <addr")
                out.attribute("address", party.address)
                out.attribute("type", ROLE_TYPES[party.role])
                out.attribute("charset", "106")
                out.raw(" />\n")
            }
            out.raw("    </addrs>\n  </mms>\n")
        }

        /** A part is always written. One whose content cannot go has no data, and is counted. */
        private fun part(
            part: FilePart,
            bytes: PartBytes,
        ) {
            out.raw("      <part")
            out.attribute("seq", if (part.type == LAYOUT_TYPE) "-1" else part.index.toString())
            out.attribute("ct", part.type)
            out.attribute("cl", part.name)
            val fits = !part.leftOut && withContent < limits.partsWithContent
            // A record holds an empty text as a part with neither a text nor a size.
            val held = part.text ?: "".takeIf { part.size == null }
            val text = held?.takeIf { fits }?.let(::asXmlKeeps)
            if (text != null && text !== held) out.changed = true
            when {
                text != null && text.length <= textRoom -> {
                    textRoom -= text.length
                    if (part.type == TEXT_TYPE) out.attribute("chset", "106")
                    out.attribute("text", text)
                    withContent++
                }

                text != null -> {
                    // Too long to keep in memory on the way back: as data it is read in pieces.
                    out.attribute("text", null)
                    out.data("data", text.toByteArray().inputStream())
                    withContent++
                }

                else -> {
                    attachment(part, bytes, fits)
                }
            }
            out.raw(" />\n")
        }

        private fun attachment(
            part: FilePart,
            bytes: PartBytes,
            fits: Boolean,
        ) {
            out.attribute("text", null)
            // Read once before anything is written: a broken picture must not stop the whole export.
            if (fits && part.size != null && isReadable(part.index, bytes)) {
                val stream = bytes.open(part.index) ?: throw IOException()
                stream.use { out.data("data", it) }
                withContent++
            } else {
                leftOut++
            }
        }

        private fun isReadable(
            index: Int,
            bytes: PartBytes,
        ): Boolean =
            try {
                bytes.open(index)?.use { stream ->
                    val buffer = ByteArray(DRAIN)
                    var size = 0L
                    do {
                        val read = stream.fill(buffer)
                        size += read
                    } while (read == buffer.size && size <= limits.attachmentBytes)
                    size <= limits.attachmentBytes
                } ?: false
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
    }
}
