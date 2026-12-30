// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A row of the SMS table as a message. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.model.partyMarkOf

internal val SMS_STUB_COLUMNS = arrayOf("_id", "date", "type", "read", "thread_id", "address", "date_sent")

internal val SMS_PARTY_COLUMNS = SMS_STUB_COLUMNS + "sub_id"

internal val SMS_COLUMNS = SMS_PARTY_COLUMNS + "body"

internal val Row.id: Long get() = number("_id") ?: 0

internal val Row.isRead: Boolean get() = number("read") == 1L

internal val Row.subId: Int? get() = number("sub_id")?.takeIf { it >= 0 }?.toInt()

@Suppress("MagicNumber") // Android's own box numbers.
private fun smsBox(type: Long?) =
    when (type) {
        1L -> MessageBox.INBOX
        2L -> MessageBox.SENT
        3L -> MessageBox.DRAFT
        4L -> MessageBox.OUTBOX
        5L -> MessageBox.FAILED
        6L -> MessageBox.QUEUED
        else -> MessageBox.UNKNOWN
    }

private fun partiesOf(
    row: Row,
    box: MessageBox,
): List<Party> {
    val role = if (box.isIncoming) PartyRole.FROM else PartyRole.TO
    return listOfNotNull(row.text("address")?.let { Party(role, it) })
}

private fun Row.dateSent() = number("date_sent")?.takeIf { it > 0 }

internal fun smsStub(row: Row): MessageStub {
    val box = smsBox(row.number("type"))
    return MessageStub(
        MessageRef(MessageKind.SMS, row.id),
        row.number("date") ?: 0,
        box,
        row.isRead,
        row.number("thread_id"),
        partyMarkOf(partiesOf(row, box)),
        row.dateSent(),
    )
}

internal fun smsMessage(row: Row) = smsMessageOf(row, row.text("body").orEmpty())

/** As [smsMessage] without the text, which the row need not hold. */
internal fun smsParties(row: Row) = smsMessageOf(row, "")

private fun smsMessageOf(
    row: Row,
    body: String,
): StoredMessage {
    val stub = smsStub(row)
    return StoredMessage(
        ref = stub.ref,
        box = stub.box,
        parties = partiesOf(row, stub.box),
        body = body,
        dateMs = stub.dateMs,
        dateSentMs = stub.dateSentMs,
        isRead = stub.isRead,
        subId = row.subId,
        threadId = stub.threadId,
    )
}
