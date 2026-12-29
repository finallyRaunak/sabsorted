// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The queries for who messages are from or to, and what the store's other queries share with them.

package com.itoolverse.sabsorted.data.store

import android.content.ContentResolver
import android.provider.Telephony
import androidx.core.net.toUri
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.StoredMessage
import kotlin.coroutines.cancellation.CancellationException

internal val SMS_URI = Telephony.Sms.CONTENT_URI
internal val MMS_URI = Telephony.Mms.CONTENT_URI

internal fun mmsWhere(selection: String?) = if (selection == null) MMS_MESSAGES else "$MMS_MESSAGES AND $selection"

internal fun ContentResolver.addressesOf(messageId: Long): List<Party> =
    mmsParties(
        rows("content://mms/$messageId/addr".toUri(), ADDRESS_COLUMNS, null, "_id") { it.copied(ADDRESS_COLUMNS) },
    )

/** One query for the messages, and for picture messages one more each for their addresses. No part is read. */
internal fun ContentResolver.partiesOf(
    kind: MessageKind,
    ids: Set<Long>,
    named: String,
): List<StoredMessage> =
    when (kind) {
        MessageKind.SMS -> {
            rows(SMS_URI, SMS_PARTY_COLUMNS, named, null, read = onlyOf(ids, ::smsParties))
        }

        MessageKind.MMS -> {
            val read = onlyOf(ids) { it.copied(MMS_PARTY_COLUMNS) }
            rows(MMS_URI, MMS_PARTY_COLUMNS, mmsWhere(named), null, read = read).mapNotNull(::headerOf)
        }
    }

// Left out when its addresses cannot be read: the others are still answered.
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote a message.
private fun ContentResolver.headerOf(row: Row): StoredMessage? =
    try {
        mmsHeader(row, addressesOf(row.id))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (unreadable: Exception) {
        null
    }
