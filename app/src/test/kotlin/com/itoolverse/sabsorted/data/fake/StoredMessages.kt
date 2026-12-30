// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.PictureNotice
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

const val MADE_UP_TIME = 1_767_225_600_000L

/** An SMS as the store holds it. [address] is the sender of a received one and the recipient of another. */
@Suppress("LongParameterList") // Every value has a default, so a test names only what it is about.
fun storedSms(
    id: Long = 1,
    address: String? = phoneSender(1),
    body: String = "Made-up test message.",
    dateMs: Long = MADE_UP_TIME,
    box: MessageBox = MessageBox.INBOX,
    dateSentMs: Long? = null,
    isRead: Boolean = false,
    subId: Int? = null,
    threadId: Long? = null,
): StoredMessage {
    val role = if (box.isIncoming) PartyRole.FROM else PartyRole.TO
    val parties = listOfNotNull(address?.let { Party(role, it) })
    return StoredMessage(
        MessageRef(MessageKind.SMS, id),
        box,
        parties,
        body,
        dateMs,
        dateSentMs,
        isRead,
        subId,
        threadId,
    )
}

@Suppress("LongParameterList") // Every value has a default, so a test names only what it is about.
fun storedMms(
    id: Long = 1,
    parties: List<Party> = listOf(Party(PartyRole.FROM, phoneSender(1))),
    dateMs: Long = MADE_UP_TIME,
    box: MessageBox = MessageBox.INBOX,
    subject: String? = null,
    parts: List<StoredPart> = listOf(textPart(0, "Made-up test message.")),
    notice: PictureNotice? = null,
    threadId: Long? = null,
): StoredMessage =
    StoredMessage(
        MessageRef(MessageKind.MMS, id),
        box,
        parties,
        "",
        dateMs,
        null,
        false,
        null,
        threadId,
        subject,
        parts,
        notice,
    )

fun textPart(
    index: Int,
    text: String,
) = StoredPart(index, "text/plain", text, text.length.toLong(), null)

fun filePart(
    index: Int,
    sha256: String?,
    contentType: String = "image/jpeg",
    byteLength: Long = 100,
) = StoredPart(index, contentType, null, byteLength, sha256)

fun StoredMessage.copy(
    ref: MessageRef = this.ref,
    isRead: Boolean = this.isRead,
) = StoredMessage(ref, box, parties, body, dateMs, dateSentMs, isRead, subId, threadId, subject, parts, notice)
