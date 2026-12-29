// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// How long a chat takes to open: one old chat of a single message, and the newest.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import android.os.SystemClock
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

private const val LONE_NUMBER = 90_400
private const val PAGE = 50
private const val LONE_AGE_MS = 3L * 365 * 86_400_000

/** One message older than all that is filled, from a number nothing else comes from. */
internal fun addLone(context: Context): Map<String, Any> {
    val dateMs = System.currentTimeMillis() - LONE_AGE_MS
    val message = Filled(phoneSender(LONE_NUMBER), "Made-up lone note", dateMs, incoming = true, isPicture = false)
    return mapOf("id" to DataWriter(context).one(message).ref)
}

/**
 * The first page of the chat of the message named [lone], as `s12`, and of the chat of the newest message; then
 * the time to archive each of them, which is taken back at once.
 */
internal suspend fun openChats(
    data: DataEntryPoint,
    lone: String,
): Map<String, Any> {
    val old = MessageRef(MessageKind.SMS, lone.drop(1).toLong())
    val newest = checkNotNull(data.store().newestStubs(StorePosition(), 1) as? StoreAnswer.Rows).value.stubs
    val (oldMs, oldCount) = openChat(data, old)
    val (newestMs, newestCount) = openChat(data, newest.first().ref)
    val (oldArchiveMs, isOldDone) = archiveChat(data, old)
    val (newestArchiveMs, isNewestDone) = archiveChat(data, newest.first().ref)
    return mapOf(
        "oldChatMs" to oldMs,
        "oldChatMessages" to oldCount,
        "newestChatMs" to newestMs,
        "newestChatMessages" to newestCount,
        "oldArchiveMs" to oldArchiveMs,
        "newestArchiveMs" to newestArchiveMs,
        "archived" to if (isOldDone && isNewestDone) 1 else 0,
    )
}

private suspend fun openChat(
    data: DataEntryPoint,
    of: MessageRef,
): Pair<Long, Int> {
    val key = chatKeyOf(data, of)
    val from = SystemClock.elapsedRealtime()
    val page = data.messages().chat(key).next(PAGE)
    return SystemClock.elapsedRealtime() - from to page.size
}

private suspend fun archiveChat(
    data: DataEntryPoint,
    of: MessageRef,
): Pair<Long, Boolean> {
    val key = chatKeyOf(data, of)
    val from = SystemClock.elapsedRealtime()
    val on = data.decisions().setArchived(key, true).outcome
    val tookMs = SystemClock.elapsedRealtime() - from
    val off = data.decisions().setArchived(key, false).outcome
    return tookMs to (on == DecisionOutcome.DONE && off == DecisionOutcome.DONE)
}

// Worked out outside the time taken: a screen has it from the list it was opened from.
private suspend fun chatKeyOf(
    data: DataEntryPoint,
    of: MessageRef,
): String {
    val message = checkNotNull(data.store().read(listOf(of)) as? StoreAnswer.Rows).value.single()
    val keys = KeyMaker(data.phone(), OwnNumbers())
    return keys.chatKey(message, data.countries().ofSim(message.subId))
}
