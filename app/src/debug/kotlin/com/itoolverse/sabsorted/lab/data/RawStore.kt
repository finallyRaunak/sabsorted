// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The messages of Android's store, listed by queries of the Lab's own, so that a store class that leaves
// some out is found out by the check.

package com.itoolverse.sabsorted.lab.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.Telephony
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef

/** Which message, its date in milliseconds and its box. */
internal class RawMessage(
    val ref: MessageRef,
    val dateMs: Long,
    val box: MessageBox,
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
            resolver.query(uri, arrayOf("_id", "date", boxColumn), selection, null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val box = boxes.getOrNull(cursor.getInt(2) - 1) ?: MessageBox.UNKNOWN
                        add(RawMessage(MessageRef(kind, cursor.getLong(0)), cursor.getLong(1) * unit, box))
                    }
                }
            }
        } catch (unreadable: Exception) {
            null
        }
}
