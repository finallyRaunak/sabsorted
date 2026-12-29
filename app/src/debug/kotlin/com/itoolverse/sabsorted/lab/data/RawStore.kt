// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The messages of Android's store, listed by queries of the Lab's own, so that a store class that leaves
// some out is found out by the check.

package com.itoolverse.sabsorted.lab.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef

/** Which message, its date in milliseconds, its box, whether it is read and its thread. */
internal class RawMessage(
    val ref: MessageRef,
    val dateMs: Long,
    val box: MessageBox,
    val isRead: Boolean,
    val threadId: Long?,
)

internal fun interface RawStore {
    /** Every message of both kinds. Null when either table could not be read, which is not "none". */
    suspend fun messages(): List<RawMessage>?
}

private val SMS_BOXES =
    listOf(MessageBox.INBOX, MessageBox.SENT, MessageBox.DRAFT, MessageBox.OUTBOX, MessageBox.FAILED, MessageBox.QUEUED)

// A picture message has no queued box.
private val MMS_BOXES = SMS_BOXES.dropLast(1)

/** A send request, a notice and a retrieved message. Other rows of the table are reports. */
internal const val MMS_ROWS = "m_type IN (128,130,132)"

private const val SECOND_MS = 1_000L
private const val ID = 0
private const val DATE = 1
private const val BOX = 2
private const val READ = 3
private const val THREAD = 4

internal class AndroidRawStore(
    private val resolver: ContentResolver,
) : RawStore {
    override suspend fun messages(): List<RawMessage>? {
        val sms = read(Telephony.Sms.CONTENT_URI, "type", null, MessageKind.SMS, SMS_BOXES, 1)
        val mms = read(Telephony.Mms.CONTENT_URI, "msg_box", MMS_ROWS, MessageKind.MMS, MMS_BOXES, SECOND_MS)
        return if (sms == null || mms == null) null else sms + mms
    }

    @Suppress("LongParameterList", "TooGenericExceptionCaught", "SwallowedException") // Never quoted.
    private fun read(
        uri: Uri,
        boxColumn: String,
        selection: String?,
        kind: MessageKind,
        boxes: List<MessageBox>,
        unit: Long,
    ): List<RawMessage>? =
        try {
            val columns = arrayOf("_id", "date", boxColumn, "read", "thread_id")
            resolver.query(uri, columns, selection, null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.message(kind, boxes, unit))
                }
            }
        } catch (unreadable: Exception) {
            null
        }
}

// The columns in the order [AndroidRawStore] asks for them.
private fun Cursor.message(
    kind: MessageKind,
    boxes: List<MessageBox>,
    unit: Long,
): RawMessage {
    val (id, date, box) = Triple(getLong(ID), getLong(DATE) * unit, boxes.getOrNull(getInt(BOX) - 1))
    val thread = if (isNull(THREAD)) null else getLong(THREAD)
    return RawMessage(MessageRef(kind, id), date, box ?: MessageBox.UNKNOWN, getInt(READ) != 0, thread)
}
