// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri
import com.itoolverse.sabsorted.lab.LabRole
import com.itoolverse.sabsorted.lab.insertRow
import com.itoolverse.sabsorted.lab.isLabEmulator

private const val UTF8_CHARSET = 106
private const val MMS_VERSION_1_2 = 18
private const val MESSAGE_CONTENT_TYPE = "application/vnd.wap.multipart.related"
private const val HIDDEN = "_id=? AND tr_id=? AND msg_box=$BOX_DRAFTS"

private val NOTICE_COLUMNS = arrayOf("_id", "tr_id", "ct_l", "sub_id", "exp", "m_size", "date")

/** One message row as it is now, in numbers only. */
class RowState(
    val id: Long,
    val type: Int,
    val box: Int,
    val parts: Int,
    val bytes: Long,
    /** Its To and Cc addresses. */
    val people: Int,
)

/** Android's store keeps a subject as its bytes read one to a character, beside its charset. */
private fun asStored(text: String) = String(text.toByteArray(), Charsets.ISO_8859_1)

private fun Cursor.text(column: String) = getString(getColumnIndexOrThrow(column)).orEmpty()

private fun Cursor.number(column: String) = getLong(getColumnIndexOrThrow(column))

/**
 * Android's store of picture messages. Every write refuses off an emulator or without the role.
 * A write that throws counts as refused; its message is dropped, since it could quote content.
 * The columns used here are the same in the provider of Android 8, 11 and 17.
 */
@Suppress("TooManyFunctions")
internal class AndroidMmsStore(
    context: Context,
) : MmsStore {
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver

    override fun notices(): List<StoredNotice>? =
        query(
            Telephony.Mms.CONTENT_URI,
            NOTICE_COLUMNS,
            "m_type=${MessageType.NOTIFICATION}",
        ) {
            val id = it.getLong(it.getColumnIndexOrThrow("_id"))
            StoredNotice(
                id = id,
                transactionId = it.text("tr_id"),
                contentLocation = it.text("ct_l"),
                sender = sender(id),
                subId = it.number("sub_id").toInt(),
                expiresAt = it.number("exp"),
                size = it.number("m_size"),
                dateSeconds = it.number("date"),
            )
        }

    override fun insertNotice(
        notice: Notice,
        subId: Int,
        nowSeconds: Long,
    ): Long {
        val values =
            row(MessageType.NOTIFICATION, subId, notice.from).apply {
                put("tr_id", notice.transactionId)
                put("ct_l", notice.contentLocation)
                put("exp", notice.expiresAt(nowSeconds))
                put("m_size", notice.size)
                put("date", nowSeconds)
                put("read", 0)
                put("seen", 0)
            }
        val id = write { insertRow { resolver.insert(Telephony.Mms.Inbox.CONTENT_URI, values) } } ?: 0
        if (id > 0) notice.from?.let { addSender(id, it) }
        return id
    }

    override fun addSender(
        noticeId: Long,
        sender: String,
    ) {
        addAddress(noticeId, ADDRESS_FROM, sender)
    }

    override fun markSeen(noticeId: Long) {
        val values = ContentValues().apply { put("seen", 1) }
        val row = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, noticeId)
        write { resolver.update(row, values, null, null) }
    }

    override fun messages(writeId: String): List<StoredMessage>? =
        query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "msg_box"), "tr_id=?", arrayOf(writeId)) {
            StoredMessage(it.getLong(0), it.getInt(1))
        }

    override fun insertHidden(
        message: Retrieved,
        writeId: String,
        notice: StoredNotice,
    ): Long {
        val values =
            row(MessageType.RETRIEVED, notice.subId, message.from ?: notice.sender).apply {
                put("msg_box", BOX_DRAFTS)
                put("tr_id", writeId)
                put("ct_t", MESSAGE_CONTENT_TYPE)
                put("date", message.dateSeconds.takeIf { it > 0 } ?: notice.dateSeconds)
                put("m_size", message.parts.sumOf { it.stored().size.toLong() })
                put("seen", 1)
                message.subject?.takeIf { it.isNotEmpty() }?.let {
                    put("sub", asStored(it))
                    put("sub_cs", UTF8_CHARSET)
                }
            }
        return write { insertRow { resolver.insert(Telephony.Mms.CONTENT_URI, values) } } ?: 0
    }

    override fun addAddress(
        messageId: Long,
        type: Int,
        number: String,
    ): Boolean {
        val values =
            ContentValues().apply {
                put("address", number)
                put("type", type)
                put("charset", UTF8_CHARSET)
            }
        val uri = "content://mms/$messageId/addr".toUri()
        return (write { insertRow { resolver.insert(uri, values) } } ?: 0) > 0
    }

    override fun addPart(
        messageId: Long,
        sequence: Int,
        part: MmsPart,
    ): Boolean {
        val values =
            ContentValues().apply {
                put("seq", sequence)
                put("ct", part.contentType)
                part.location?.let { put("cl", it) }
                part.contentId?.let { put("cid", it) }
                if (part.isText) {
                    put("chset", UTF8_CHARSET)
                    put("text", part.text())
                }
            }
        val uri = "content://mms/$messageId/part".toUri()
        val id = write { insertRow { resolver.insert(uri, values) } } ?: 0
        if (id <= 0 || part.isText) return id > 0
        return write { resolver.openOutputStream(partUri(id))?.use { it.write(part.data) } != null } ?: false
    }

    override fun holds(
        messageId: Long,
        message: Retrieved,
        sender: String?,
    ): Boolean =
        holdsSubject(messageId, message.subject) &&
            holdsAddresses(messageId, addressesOf(message, sender)) &&
            holdsParts(messageId, message.parts)

    private fun holdsSubject(
        messageId: Long,
        subject: String?,
    ): Boolean {
        val row = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, messageId)
        val stored = query(row, arrayOf("sub"), null) { it.text("sub") } ?: return false
        return stored.singleOrNull() == subject?.let(::asStored).orEmpty()
    }

    private fun holdsAddresses(
        messageId: Long,
        expected: List<Pair<String, Int>>,
    ): Boolean {
        val uri = "content://mms/$messageId/addr".toUri()
        val stored =
            query(uri, arrayOf("address", "type"), null) { it.text("address") to it.number("type").toInt() }
                ?: return false
        return stored.map { it.toString() }.sorted() == expected.map { it.toString() }.sorted()
    }

    private fun holdsParts(
        messageId: Long,
        expected: List<MmsPart>,
    ): Boolean {
        val stored = parts(messageId) ?: return false
        return stored.size == expected.size &&
            stored.zip(expected).all { (row, part) ->
                val bytes = if (part.isText) row.second?.toByteArray() else read(row.first)
                bytes != null && bytes.contentEquals(part.stored())
            }
    }

    // The provider marks a draft read, so the commit marks the message unread again.
    override fun commit(
        messageId: Long,
        writeId: String,
    ): Boolean {
        val values =
            ContentValues().apply {
                put("msg_box", BOX_INBOX)
                put("read", 0)
            }
        return write { resolver.update(Telephony.Mms.CONTENT_URI, values, HIDDEN, hidden(messageId, writeId)) } == 1
    }

    // Deleting a message row also deletes its addresses and parts.
    override fun deleteHidden(
        messageId: Long,
        writeId: String,
    ): Boolean = write { resolver.delete(Telephony.Mms.CONTENT_URI, HIDDEN, hidden(messageId, writeId)) } == 1

    override fun deleteNotice(notice: StoredNotice): Boolean =
        write {
            resolver.delete(
                Telephony.Mms.CONTENT_URI,
                "_id=? AND m_type=${MessageType.NOTIFICATION} AND tr_id=? AND ct_l=?",
                arrayOf(notice.id.toString(), notice.transactionId, notice.contentLocation),
            )
        } == 1

    /** Every picture message row. Null when the store could not be asked. */
    fun rows(): List<RowState>? =
        query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "m_type", "msg_box"), null) { cursor ->
            val id = cursor.getLong(0)
            // A query that failed is no row without parts: the whole look fails instead.
            val parts = checkNotNull(parts(id))
            val bytes = parts.sumOf { (partId, text) -> (text?.toByteArray() ?: read(partId))?.size?.toLong() ?: 0 }
            val to = "type IN ($ADDRESS_TO, $ADDRESS_CC)"
            val people = query("content://mms/$id/addr".toUri(), arrayOf("type"), to) { 1 }.orEmpty()
            RowState(id, cursor.getInt(1), cursor.getInt(2), parts.size, bytes, people.size)
        }

    /** Empties the picture message store of the emulator. */
    fun deleteAll() {
        write { resolver.delete(Telephony.Mms.CONTENT_URI, null, null) }
    }

    /** Id and text of each part; the text is null for a part kept in a file. */
    private fun parts(messageId: Long): List<Pair<Long, String?>>? =
        query("content://mms/$messageId/part".toUri(), arrayOf("_id", "text"), null, order = "seq, _id") {
            it.getLong(0) to it.getString(1)
        }

    private fun read(partId: Long): ByteArray? =
        runCatching { resolver.openInputStream(partUri(partId))?.use { it.readBytes() } }.getOrNull()

    private fun sender(id: Long): String? =
        query("content://mms/$id/addr".toUri(), arrayOf("address"), "type=$ADDRESS_FROM") { it.getString(0) }
            ?.firstOrNull()

    private fun row(
        type: Int,
        subId: Int,
        from: String?,
    ) = ContentValues().apply {
        put("m_type", type)
        put("v", MMS_VERSION_1_2)
        if (subId >= 0) put("sub_id", subId)
        // The provider has no address column here, so the thread is worked out first.
        from
            ?.let { runCatching { Telephony.Threads.getOrCreateThreadId(context, setOf(it)) }.getOrNull() }
            ?.let { put("thread_id", it) }
    }

    private fun <T> write(change: () -> T): T? =
        if (isLabEmulator() && LabRole(context).isHeld()) runCatching(change).getOrNull() else null

    @Suppress("LongParameterList")
    private fun <T> query(
        uri: Uri,
        columns: Array<String>,
        selection: String?,
        args: Array<String>? = null,
        order: String? = null,
        read: (Cursor) -> T,
    ): List<T>? =
        runCatching {
            resolver.query(uri, columns, selection, args, order)?.use { cursor ->
                buildList { while (cursor.moveToNext()) add(read(cursor)) }
            }
        }.getOrNull()

    private fun partUri(id: Long) = "content://mms/part/$id".toUri()

    private fun hidden(
        messageId: Long,
        writeId: String,
    ) = arrayOf(messageId.toString(), writeId)
}
