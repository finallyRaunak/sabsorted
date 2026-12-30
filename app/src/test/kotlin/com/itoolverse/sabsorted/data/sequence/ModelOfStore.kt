// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One helper for each thing a step does to the model.
@file:Suppress("TooManyFunctions")

// The model of the store: what is at each id, and which message it is.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.repository.Pager
import com.itoolverse.sabsorted.data.sync.toOwnNumbers
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

private val ownParty = OwnNumbers(listOf(phoneSender(OWN_NUMBER)))

internal fun SequenceApp.identOf(message: StoredMessage) = exactPrintOf(message, ownParty)

internal suspend fun SequenceApp.keys() = KeyMaker(phone, settings.state.first().toOwnNumbers())

internal suspend fun SequenceApp.keyOf(one: Live) = keys().chatKey(one.full, null)

internal suspend fun SequenceApp.senderKeyOf(one: Live) =
    if (one.full.box.isIncoming) keys().senderKey(one.full.sender, null)?.value else null

internal fun textOf(message: StoredMessage) =
    (listOfNotNull(message.subject) + message.parts.mapNotNull { it.text } + message.body).joinToString("\n")

internal fun hasCode(message: StoredMessage) = "OTP" in textOf(message)

internal fun SequenceApp.freeId(
    kind: MessageKind,
    choice: Int,
): Long {
    val used = live.keys.filter { it.kind == kind }.mapTo(mutableSetOf()) { it.id }
    val top = (used.maxOrNull() ?: 0) + 1
    // Mostly as the SMS table gives ids; now and then one that is free lower down.
    return if (choice % 4 == 0) (1..top).first { it !in used } else top
}

/** Puts a message with this content at [ref]; what was there is another message, and gone. */
internal fun SequenceApp.place(
    ref: MessageRef,
    full: StoredMessage,
    family: Int,
    unread: Set<Int> = emptySet(),
    arrives: Boolean = true,
): Live {
    val before = live[ref]?.uid?.takeIf { it.isNoteWhole == false || it.mayHaveNoteOf.isNotEmpty() }
    gone(ref)
    val message = full.with(ref = ref)
    val ident = identOf(message)
    val known = uids.filter { it.ident == ident }
    val back = known.filter { uid -> live.values.none { it.uid === uid } }
    val uid =
        back.minByOrNull { it.number }
            ?: Uid(uids.size + 1, family, ident, message).also { uids += it }
    if (known.isNotEmpty() && known != listOf(uid)) (known + uid).forEach { it.isTwin = true }
    val one = Live(uid, ref, message)
    one.unread += unread
    uid.wasUnread = uid.wasUnread || unread.isNotEmpty()
    one.isLinkDue = known.isNotEmpty() || uids.any { it.family == family && it !== uid }
    live[ref] = one
    if (before != null && before !== uid) uid.mayHaveNoteOf = uid.mayHaveNoteOf + before + before.mayHaveNoteOf
    val contents = contentAt.getOrPut(ref to message.dateMs) { mutableSetOf() }
    one.isUnindexed = contents.any { it != ident }
    contents += ident
    store.replace(ref, one.stored())
    if (arrives) broughtBack(one)
    val copies = live.values.count { it.uid.ident == ident }
    mostCopies.merge(ident, copies, ::maxOf)
    isIndexClean = false
    return one
}

// A message newer than its chat's archive mark brings the chat back: when, hangs on when sync sees it.
internal fun SequenceApp.broughtBack(one: Live) {
    runBlocking {
        if (one.full.box == MessageBox.DRAFT) return@runBlocking
        // Also of a mark taken off now: an Undo may put it back.
        uids.forEach { it.dec.mayBeUnarchived = true }
    }
}

internal fun SequenceApp.gone(ref: MessageRef) {
    val one = live.remove(ref) ?: return
    one.uid.isAtDecidedPlace = false
    if (one.unread.isNotEmpty() || one.uid.isNoteWhole == false) one.uid.isLoose = true
    store.remove(ref)
    isIndexClean = false
}

internal fun SequenceApp.rewrite(one: Live) {
    store.replace(one.ref, one.stored())
    isIndexClean = false
}

internal fun SequenceApp.fail(
    rule: String,
    detail: String,
): Nothing = throw Wrong(rule, detail)

internal fun say(one: Live) = "${one.ref.kind}${one.ref.id}/u${one.uid.number}"

internal suspend fun <T> SequenceApp.toEnd(pager: Pager<T>): List<T> {
    val limit = limits.nextInt(1, 7)
    val found = mutableListOf<T>()
    do {
        val page = pager.next(limit)
        found += page
    } while (page.isNotEmpty())
    return found
}

/** A code is never marked, and a text that cannot be read counts as one. */
internal fun mayBeMarked(message: StoredMessage) =
    !hasCode(message) && message.parts.none { it.contentType == "text/plain" && it.text == null }
