// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Whether a message is compatible with the one a note was made of: nothing contradicts (DATA-42).

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

private const val MILLIS = 1_000L
private const val NATIONAL_DIGITS = 10
private const val HOME_COUNTRY = "IN"

/**
 * A note holds no address, only the exact print. So a message is compatible only when writing it in another
 * allowed way gives that very print: the time with or without milliseconds, an address with or without its
 * country code, a subject there or not. Whatever cannot be shown so counts as a contradiction.
 */
internal fun isCompatible(
    message: StoredMessage,
    note: MessageDecisionRow,
    own: OwnNumbers,
    formatter: NumberFormatter,
): Boolean {
    val sameSecond = Math.floorDiv(message.dateMs, MILLIS) == Math.floorDiv(note.dateMs, MILLIS)
    val oneWithoutMillis = message.dateMs % MILLIS == 0L || note.dateMs % MILLIS == 0L
    if (message.dateMs != note.dateMs && !(sameSecond && oneWithoutMillis)) return false
    val subjects = listOf(message.subject, null).distinct()
    val country = note.country ?: HOME_COUNTRY
    val addresses =
        listOf<(String) -> String?>(
            { it },
            { address -> national(address) },
            { address -> national(address)?.let { "0$it" } },
            { address -> withCode(address, country, formatter) },
        )
    return addresses.any { written ->
        val parties = message.parties.map { Party(it.role, written(it.address) ?: it.address) }
        subjects.any { subject ->
            isExactPrintOf(note.exactPrint, message.written(parties, note.dateMs, subject), own)
        }
    }
}

// The number without its country code, when it has one.
private fun national(address: String): String? =
    address.takeIf { it.startsWith("+") && it.length > NATIONAL_DIGITS + 1 }?.takeLast(NATIONAL_DIGITS)

private fun StoredMessage.written(
    parties: List<Party>,
    dateMs: Long,
    subject: String?,
) = StoredMessage(ref, box, parties, body, dateMs, dateSentMs, isRead, subId, threadId, subject, parts, notice)

private fun withCode(
    address: String,
    country: String,
    formatter: NumberFormatter,
): String? = address.takeUnless { it.startsWith("+") }?.let { formatter.toE164(it.trimStart('0'), country) }
