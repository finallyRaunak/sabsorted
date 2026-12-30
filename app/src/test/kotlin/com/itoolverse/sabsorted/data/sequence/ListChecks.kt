// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One check for each thing a list must hold.
@file:Suppress(
    "SwallowedException",
    "LongMethod",
    "CyclomaticComplexMethod",
    "ComplexCondition",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth",
    "ThrowsCount",
)

// Every list and chat against the model, after each step.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.ListUnavailable
import com.itoolverse.sabsorted.data.repository.ShownChat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal val HIDDEN_PLACES = setOf(MessagePlace.BIN, MessagePlace.SPAM, MessagePlace.BLOCKED)

internal suspend fun SequenceApp.check() {
    if (settings.state.first().ownNumbersUnfinished) return
    try {
        checkLists()
        checkSearch()
    } catch (unavailable: ListUnavailable) {
        if (isUserThere) fail("a list is unavailable", "with both databases there")
    }
    if (isIndexClean) checkRows()
}

/** With changes watched, what is shared may be behind for a moment. */
internal suspend fun SequenceApp.checkSoon() {
    if (!isWatched) return check()
    var last: Wrong? = null
    repeat(40) {
        last =
            try {
                check()
                return
            } catch (wrong: Wrong) {
                wrong
            }
        delay(25)
    }
    throw last!!
}

internal suspend fun SequenceApp.checkLists() {
    val all = live.values.filter { it.full.box != MessageBox.DRAFT }
    val expected = all.associateWith { expected(it) }
    val keyOf = all.associateWith { keyOf(it) }
    val shown = mutableMapOf<MessagePlace, List<ShownChat>>()
    for (place in MessagePlace.entries) {
        val chats = toEnd(lists.chats(place))
        shown[place] = chats
        if (chats.map { it.chatKey }.distinct().size != chats.size) fail("a chat twice in one list", "$place")
        val sorted = chats.map { it.newest.listDateMs }
        if (sorted != sorted.sortedDescending() && !isSentChanged) fail("a list out of order", "$place")
    }

    fun newestIn(
        place: MessagePlace,
        key: String,
    ) = shown.getValue(place).singleOrNull { it.chatKey == key }?.newest
    // user.db is refused: rows alone speak, so only what may never be missed is looked at.
    val isBlind = !isUserThere
    for ((place, chats) in shown) {
        for (chat in chats) {
            val one = live[chat.newest.handle.ref] ?: fail("a list shows a message that is gone", "$place")
            handles += chat.newest.handle to one.uid
            if (chat.newest.body.trim() != textOf(one.stored()).trim()) fail("a list shows other text", say(one))
            val may = expected[one] ?: fail("a list shows a draft", say(one))
            if (one.isOldMoved) continue
            if (keyOf[one] != chat.chatKey) fail("a list shows a message in another chat", "$place ${say(one)}")
            if (!isBlind && chat.newest.place !in may.places) {
                fail("a message is in the wrong place", "${say(one)} in ${chat.newest.place}, may be ${may.places}")
            }
        }
    }
    val both =
        shown.getValue(MessagePlace.INBOX).map { it.chatKey }.toSet() intersect
            shown.getValue(MessagePlace.ARCHIVE).map { it.chatKey }.toSet()
    if (both.isNotEmpty() && !isBlind) fail("a chat in the inbox and in Archive", "${both.size}")
    val listKeys = shown.values.flatten().map { it.chatKey }
    val starSeen = mutableSetOf<MessageRef>()
    val places = mutableMapOf<MessageRef, MessagePlace>()
    for (key in (keyOf.values + listKeys).distinct()) {
        val chat = toEnd(lists.chat(key))
        val refs = chat.map { it.handle.ref }
        if (refs.distinct().size != refs.size) fail("a message twice in its chat", "$refs")
        val order = chat.map { it.listDateMs }
        if (order != order.sortedDescending() && !isSentChanged) fail("a chat out of order", "$refs")
        for (message in chat) {
            val one = live[message.handle.ref] ?: fail("a chat shows a message that is gone", "")
            handles += message.handle to one.uid
            places[one.ref] = message.place
            if (message.body.trim() != textOf(one.stored()).trim()) fail("a chat shows other text", say(one))
            val may = expected[one] ?: fail("a chat shows a draft", say(one))
            if (one.isOldMoved) continue
            if (keyOf[one] != key) fail("a chat shows a message of another", say(one))
            if (isBlind) continue
            if (message.place !in may.places) {
                fail("a message is in the wrong place", "${say(one)} in ${message.place}, may be ${may.places}")
            }
            if (may.star != null && message.isStarred != may.star) {
                fail("a star is wrong", "${say(one)} is ${message.isStarred}")
            }
            val wanted = one.uid.dec.category
            if (may.isSure && wanted != null && message.category != null && message.category != wanted) {
                if (!mayBeOther(one)) fail("a chosen category is lost", say(one))
            }
            if (message.isStarred) starSeen += one.ref
        }
        val members = all.filter { keyOf[it] == key && !it.isOldMoved }
        for (one in members) {
            if (one.ref in refs) continue
            val may = expected.getValue(one).places intersect HIDDEN_PLACES
            if (may.isEmpty()) fail("a message is missing from its chat", say(one))
            val isListed =
                may.any { place ->
                    val newest = newestIn(place, key)
                    newest != null && (newest.handle.ref == one.ref || newest.listDateMs >= one.full.dateMs)
                }
            if (!isListed && !isBlind) fail("a message is nowhere", "${say(one)}, may be $may")
        }
        if (members.size == all.count { keyOf[it] == key } && !isBlind && all.none { it.isOldMoved }) {
            val side = chat.firstOrNull()?.place
            val inbox = newestIn(MessagePlace.INBOX, key)
            val archive = newestIn(MessagePlace.ARCHIVE, key)
            val at = if (inbox != null) MessagePlace.INBOX else MessagePlace.ARCHIVE.takeIf { archive != null }
            if (at != side) fail("a chat is on the wrong side", "in $at, its newest in $side")
            val newest = (inbox ?: archive)?.handle?.ref
            if (newest != refs.firstOrNull()) fail("a chat is shown by another than its newest", "$newest $refs")
        }
    }
    if (isBlind) return
    val starred = toEnd(lists.starred())
    val starredRefs = starred.map { it.handle.ref }
    if (starredRefs.distinct().size != starredRefs.size) fail("a message twice in Starred", "$starredRefs")
    if ((starSeen - starredRefs.toSet()).isNotEmpty()) fail("a starred message is not in Starred", "$starSeen")
    for (one in all) {
        val may = expected.getValue(one)
        val isIn = one.ref in starredRefs
        if (isIn && may.star == false) fail("Starred shows a message never starred", say(one))
        if (isIn && may.places == setOf(MessagePlace.BIN)) fail("Starred shows a binned message", say(one))
        if (!isIn && may.star == true && MessagePlace.BIN !in may.places) fail("Starred misses one", say(one))
    }
    checkCopies(all, places)
}

internal fun SequenceApp.mayBeOther(one: Live) = one.uid.isTwin || one.isLinkDue || one.uid.isLoose
