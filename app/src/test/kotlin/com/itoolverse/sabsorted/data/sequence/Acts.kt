// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The model of every act, one case after another.
@file:Suppress(
    "SwallowedException",
    "LongMethod",
    "CyclomaticComplexMethod",
    "ComplexCondition",
    "LongParameterList",
    "NestedBlockDepth",
    "TooManyFunctions",
    "MaxLineLength",
)

// What the person and the app do, and what the model takes from it.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun SequenceApp.act(
    targets: List<Pair<Live, List<Pair<String, (Dec) -> Unit>>>>,
    others: List<Back> = emptyList(),
    run: suspend () -> Decided,
) {
    val decided = run()
    if (!isUserThere) {
        if (decided.outcome != DecisionOutcome.UNAVAILABLE) fail("an act is called saved", "user.db refused")
        return
    }
    if (decided.outcome == DecisionOutcome.UNAVAILABLE) fail("an act is not saved", "both databases there")
    if (decided.outcome != DecisionOutcome.DONE) return
    val number = ++acts
    val steps = mutableListOf<Back>()
    for ((one, sets) in targets) {
        val uid = one.uid
        val dec = uid.dec
        val isUnread = one.unread.isNotEmpty()
        // An older note was not found yet, and waits on beside the new one: documented.
        if (one.isLinkDue &&
            (uid.everBinned || uid.everArchived || uid.everMarked || uid.everStarred || uid.everCorrected)
        ) {
            uid.isLoose = true
        }
        // The note of before is not seen while a part is unread: the act makes another beside it.
        if (isUnread &&
            (uid.isNoteWhole == true || (uid.isNoteWhole == false && !uid.unreadThen.containsAll(one.unread)))
        ) {
            uid.isLoose = true
            dec.binned = false
            dec.archivedAt = null
            dec.markedAt = null
        }
        if (uid.isNoteWhole == null || isUnread) uid.isNoteWhole = !isUnread
        if (isUnread) uid.unreadThen = one.unread.toSet()
        if (!one.isLinkDue) uid.isAtDecidedPlace = true
        for ((field, set) in sets) {
            val before = copyOf(dec)
            set(dec)
            val after = copyOf(dec)
            val key = "${uid.number}:$field"
            lastSet[key] = number
            steps +=
                Back(listOf(key)) {
                    if (valueOf(dec, field) == valueOf(after, field)) putBack(dec, before, field)
                }
        }
        uid.everBinned = uid.everBinned || dec.binned
        if (sets.any { it.first != "star" && it.first != "category" }) uid.timesHidden++
        uid.everArchived = uid.everArchived || dec.archivedAt != null
        uid.everMarked = uid.everMarked || dec.markedAt != null
        uid.everCorrected = uid.everCorrected || dec.category != null
        uid.everStarred = uid.everStarred || dec.starred
        if (dec.binned) mostCopies[uid.ident] = live.values.count { it.uid.ident == uid.ident }
    }
    others.filter { decided.undo != null || it.isRepeatLater }.forEach { back ->
        back.keys.forEach {
            lastSet[it] =
                number
        }
    }
    decided.undo?.let { undos.addLast(Taken(it, number, steps + others)) }
}

internal fun SequenceApp.copyOf(dec: Dec) =
    Dec().also {
        it.starred = dec.starred
        it.category = dec.category
        it.binned = dec.binned
        it.archivedAt = dec.archivedAt
        it.markedAt = dec.markedAt
        it.notSpamAt = dec.notSpamAt
        it.mayBeUnarchived = dec.mayBeUnarchived
    }

internal fun SequenceApp.valueOf(
    dec: Dec,
    field: String,
): Any? =
    when (field) {
        "star" -> dec.starred
        "category" -> dec.category
        "bin" -> dec.binned
        "archive" -> dec.archivedAt
        else -> dec.markedAt to dec.notSpamAt
    }

internal fun SequenceApp.putBack(
    dec: Dec,
    from: Dec,
    field: String,
) {
    when (field) {
        "star" -> {
            dec.starred = from.starred
        }

        "category" -> {
            dec.category = from.category
        }

        "bin" -> {
            dec.binned = from.binned
        }

        "archive" -> {
            dec.archivedAt = from.archivedAt
            dec.mayBeUnarchived = dec.mayBeUnarchived || from.mayBeUnarchived
        }

        else -> {
            dec.markedAt = from.markedAt
            dec.notSpamAt = from.notSpamAt
        }
    }
}

internal suspend fun SequenceApp.shownNow(choice: Int): Pair<MessageHandle, Live>? {
    val chats = MessagePlace.entries.flatMap { place -> toEnd(lists.chats(place)).map { it.newest } }
    val inChats = chats.map { it.chatKey }.distinct().flatMap { toEnd(lists.chat(it)) }
    val message = (chats + inChats).distinctBy { it.handle.ref }.sortedBy { it.handle.ref.id }.pick(choice)
    val one = message?.let { live[it.handle.ref] }
    return if (one == null) null else message.handle to one
}

internal suspend fun SequenceApp.ofChat(key: String) =
    live.values.filter {
        it.full.box != MessageBox.DRAFT &&
            keyOf(it) == key
    }

internal suspend fun SequenceApp.someChat(choice: Int): String? {
    val keys = MessagePlace.entries.flatMap { place -> toEnd(lists.chats(place)).map { it.chatKey } }
    return keys.distinct().sorted().pick(choice)
}

internal fun SequenceApp.setOn(
    set: MutableSet<String>,
    opposite: MutableSet<String>,
    key: String,
    isOn: Boolean,
    name: String,
): Back {
    val had = key in set
    val other = key in opposite
    if (isOn) {
        set += key
        opposite -= key
    } else {
        set -= key
    }
    val keys = listOf("$name:$key")
    return Back(keys, isOn) {
        if (isOn != had) {
            if (had) {
                set += key
            } else {
                set -= key
            }
        }
        if (isOn && other) opposite += key
    }
}

internal suspend fun SequenceApp.finishedClean(end: PassEnd) {
    val finished = access.derived { it.dao().state(SyncKey.IMPORT_FINISHED) != null } == true
    isImported = finished
    if (end != PassEnd.CLEAN || !finished || !isUserThere || store.failNext > 0) {
        store.failNext = 0
        return
    }
    // What is linked by now is found; a note made while a part was unread takes the print of the whole.
    live.values.forEach {
        it.isLinkDue = false
        it.isRereadDue = false
        if (it.unread.isEmpty() && it.uid.isNoteWhole == false) it.uid.isNoteWhole = true
    }
    isIndexClean = true
}

internal suspend fun SequenceApp.start() {
    // Once in a process, as the app does.
    val first = startup.run()
    if (first.isImportDue || !isImported) {
        val end = import.run()
        if (end == ImportEnd.FINISHED) isImported = true
        live.values.forEach { it.isUnindexed = it.isUnindexed && !first.isImportDue }
    }
    val second = startup.run()
    val isClean = second.failed.isEmpty() && first.failed.isEmpty()
    finishedClean(if (isClean) PassEnd.CLEAN else PassEnd.FAILED)
    if (isClean && isUserThere) contactsDone()
}

internal fun SequenceApp.contactsDone() {
    if (!phone.contactsAllowed) {
        isWithdrawnDone = true
        indexedNames = emptyMap()
    } else if (phone.contacts != null) {
        isWithdrawnDone = false
        indexedNames = names.toMap()
    }
}

internal fun SequenceApp.changeContacts() {
    phone.contacts = names.map { (sender, name) -> Contact(phoneSender(sender), name) }
    isIndexClean = false
    if (!phone.contactsAllowed) return
    indexedNames = emptyMap()
}

internal suspend fun SequenceApp.death(op: Op) {
    driver.dieAt = driver.steps + 1 + op.a % 40
    isIndexClean = false
    withTimeoutOrNull(LIMIT_MS) {
        try {
            when (op.b % 4) {
                0 -> sync.onStoreChanged()
                1 -> sync.onAppOpened()
                2 -> startup.run()
                else -> import.run()
            }
        } catch (died: Died) {
            Unit
        }
    } ?: fail("a death hangs", "")
    restart()
    if (op.c % 2 == 0) start()
    live.values.forEach { if (isIndexClean) it.isOldMoved = false }
}
