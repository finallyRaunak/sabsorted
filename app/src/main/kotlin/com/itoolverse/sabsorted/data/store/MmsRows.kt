// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The rows of a picture message, from its own table, its addresses and its parts. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.identity.OWN_ADDRESS_TOKEN
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.PictureNotice
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart

private const val NOTIFICATION = 130L

/** Messages only: a send request, a notice and a retrieved message. Other rows are reports about them. */
internal const val MMS_MESSAGES = "m_type IN (128,130,132)"

internal val MMS_STUB_COLUMNS = arrayOf("_id", "date", "msg_box", "read", "thread_id", "date_sent")

internal val MMS_PARTY_COLUMNS = MMS_STUB_COLUMNS + "sub_id"

internal val MMS_COLUMNS = MMS_PARTY_COLUMNS + arrayOf("m_type", "sub", "sub_cs", "tr_id", "ct_l", "m_size")

internal val ADDRESS_COLUMNS = arrayOf("address", "type")

internal val PART_COLUMNS = arrayOf("_id", "seq", "ct", "text")

@Suppress("MagicNumber") // Android's own box numbers.
private fun mmsBox(box: Long?) =
    when (box) {
        1L -> MessageBox.INBOX
        2L -> MessageBox.SENT
        3L -> MessageBox.DRAFT
        4L -> MessageBox.OUTBOX
        5L -> MessageBox.FAILED
        else -> MessageBox.UNKNOWN
    }

private fun millisOf(seconds: Long) = seconds.coerceIn(-MAX_DATE_SECONDS, MAX_DATE_SECONDS) * MILLIS

internal fun mmsStub(row: Row) =
    MessageStub(
        MessageRef(MessageKind.MMS, row.id),
        millisOf(row.number("date") ?: 0),
        mmsBox(row.number("msg_box")),
        row.isRead,
        row.number("thread_id"),
        dateSentMs = row.number("date_sent")?.takeIf { it > 0 }?.let(::millisOf),
    )

/** As [mmsMessage] without what the text, subject and parts would take. */
internal fun mmsHeader(
    row: Row,
    parties: List<Party>,
) = mmsOf(row, parties, emptyList(), subject = null, notice = null)

internal fun mmsMessage(
    row: Row,
    parties: List<Party>,
    parts: List<StoredPart>,
): StoredMessage {
    val isNotice = row.number("m_type") == NOTIFICATION
    val notice =
        if (isNotice) PictureNotice(row.text("tr_id"), row.text("ct_l"), row.number("m_size")) else null
    return mmsOf(row, parties, parts, subjectOf(row.text("sub"), row.number("sub_cs")), notice)
}

private fun mmsOf(
    row: Row,
    parties: List<Party>,
    parts: List<StoredPart>,
    subject: String?,
    notice: PictureNotice?,
): StoredMessage {
    val stub = mmsStub(row)
    return StoredMessage(
        ref = stub.ref,
        box = stub.box,
        parties = parties,
        body = parts.filter { mimeType(it.contentType) == TEXT_TYPE }.joinToString("") { it.text.orEmpty() },
        dateMs = stub.dateMs,
        dateSentMs = stub.dateSentMs,
        isRead = stub.isRead,
        subId = row.subId,
        threadId = stub.threadId,
        subject = subject,
        parts = parts,
        notice = notice,
    )
}

/**
 * The message of [row], or null when it has gone since [row] was read. One with no address and no part is
 * asked about again, by [stillThere]: a message deleted in between looks like that.
 */
internal fun wholeMmsOf(
    row: Row,
    parties: List<Party>,
    parts: List<StoredPart>,
    stillThere: () -> Boolean,
): StoredMessage? = if (parties.isEmpty() && parts.isEmpty() && !stillThere()) null else mmsMessage(row, parties, parts)

/** The addresses with a known role, in the order given, without the placeholder for this phone. */
@Suppress("MagicNumber") // The address types of a picture message.
internal fun mmsParties(rows: List<Row>): List<Party> =
    rows.mapNotNull { row ->
        val role =
            when (row.number("type")) {
                137L -> PartyRole.FROM
                151L -> PartyRole.TO
                130L -> PartyRole.CC
                129L -> PartyRole.BCC
                else -> null
            }
        val address = row.text("address")?.takeUnless { it.equals(OWN_ADDRESS_TOKEN, ignoreCase = true) }
        if (role == null || address == null) null else Party(role, address)
    }
