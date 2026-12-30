// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Paging by key over both kinds together, newest first. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageKind

internal const val MILLIS = 1_000L

// The date as a whole number, whatever the column holds, as Row.number reads it. Without this a date that is
// missing or is text sorts apart from the numbers, and its row or every row after it is on no page.
private const val DATE_KEY = "CAST(ifnull(date,0) AS INTEGER)"

/** The most seconds a date can have and still be counted in milliseconds. */
internal const val MAX_DATE_SECONDS = Long.MAX_VALUE / MILLIS

private fun dateKey(kind: MessageKind) =
    if (kind == MessageKind.SMS) DATE_KEY else "max(min($DATE_KEY,$MAX_DATE_SECONDS),-$MAX_DATE_SECONDS)"

internal fun newestFirstOrder(kind: MessageKind) = "${dateKey(kind)} DESC, _id DESC"

internal class MergedPage<T>(
    val items: List<T>,
    val next: StorePosition,
    val isLast: Boolean,
)

/**
 * One page of [sms] and [mms] together: by date, then id, then SMS first. Each list holds the newest rows of
 * its kind after its position in [after], at least [limit] + 1 of them where the kind has that many.
 */
internal fun <T> mergePage(
    sms: List<T>,
    mms: List<T>,
    after: StorePosition,
    limit: Int,
    at: (T) -> StorePosition.At,
): MergedPage<T> {
    val all = sms.map { MessageKind.SMS to it } + mms.map { MessageKind.MMS to it }
    val page =
        all
            .sortedWith(
                compareByDescending<Pair<MessageKind, T>> { at(it.second).dateMs }
                    .thenByDescending { at(it.second).id }
                    .thenBy { it.first },
            ).take(limit.coerceAtLeast(0))

    fun last(
        kind: MessageKind,
        before: StorePosition.At?,
    ) = page.lastOrNull { it.first == kind }?.let { at(it.second) } ?: before

    return MergedPage(
        page.map { it.second },
        StorePosition(last(MessageKind.SMS, after.sms), last(MessageKind.MMS, after.mms)),
        isLast = all.size <= limit,
    )
}

// The numbers are written into the selection, not bound: a bound value is text, and an expression such as
// DATE_KEY does not turn text into a number before comparing.

/** The rows of [kind] that come after [at] in newest-first order; null when that is all of them. */
internal fun afterSelection(
    kind: MessageKind,
    at: StorePosition.At?,
): String? {
    if (at == null) return null
    val key = dateKey(kind)
    val date = storeDate(kind, at.dateMs)
    return if (date == null) {
        "$key<=${Math.floorDiv(at.dateMs, MILLIS)}"
    } else {
        "($key<$date OR ($key=$date AND _id<${at.id}))"
    }
}

/** The rows of [kind] dated exactly [dateMs]; null when there can be none. */
internal fun atSelection(
    kind: MessageKind,
    dateMs: Long,
): String? = storeDate(kind, dateMs)?.let { "${dateKey(kind)}=$it" }

/** The rows of [kind] in the second that starts at [secondMs]. */
internal fun secondSelection(
    kind: MessageKind,
    secondMs: Long,
): String {
    val key = dateKey(kind)
    return when (kind) {
        MessageKind.SMS -> "$key>=$secondMs AND $key<=${secondMs + MILLIS - 1}"
        MessageKind.MMS -> "$key=${Math.floorDiv(secondMs, MILLIS)}"
    }
}

// The picture message table counts whole seconds.
private fun storeDate(
    kind: MessageKind,
    dateMs: Long,
): Long? =
    when {
        kind == MessageKind.SMS -> dateMs
        Math.floorMod(dateMs, MILLIS) == 0L -> Math.floorDiv(dateMs, MILLIS)
        else -> null
    }
