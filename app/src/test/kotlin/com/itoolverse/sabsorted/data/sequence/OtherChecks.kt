// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One check for each thing that must hold.
@file:Suppress(
    "LongMethod",
    "CyclomaticComplexMethod",
    "ComplexCondition",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth",
    "MaxLineLength",
)

// Copies, search, rows and alerts against the model.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.SearchPosition
import com.itoolverse.sabsorted.data.repository.ShownMessage
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first

// Of equal messages no more are hidden than were binned.
internal fun SequenceApp.checkCopies(
    all: List<Live>,
    places: Map<MessageRef, MessagePlace>,
) {
    all.groupBy { it.uid.ident }.filter { it.value.size > 1 }.forEach { (ident, copies) ->
        val hidden = copies.count { it.ref !in places }
        val may = uids.filter { it.ident == ident }.sumOf { it.timesHidden }
        val others = spamRules.isNotEmpty() || blocked.isNotEmpty()
        if (hidden > may && !others && wordRules.isEmpty() &&
            copies.none { it.isOldMoved || it.uid.mayHaveNoteOf.isNotEmpty() }
        ) {
            fail("more copies hidden than binned", "$hidden of ${copies.map { say(it) }}, $may binned")
        }
    }
}

internal suspend fun SequenceApp.found(typed: String): Pair<List<ShownMessage>, Boolean> {
    val hits = mutableListOf<ShownMessage>()
    var after: SearchPosition? = null
    var complete = true
    do {
        val page = search.search(typed, SearchFilter(), after, limits.nextInt(1, 7))
        hits += page.messages
        complete = complete && page.complete
        after = page.next
    } while (after != null)
    return hits to complete
}

internal suspend fun SequenceApp.checkSearch() {
    val all = live.values.toList()
    val words = uids.map { it.family }.distinct()
    for (word in words) {
        val typed = "qx${word}x"
        val (hits, complete) = found(typed)
        val refs = hits.map { it.handle.ref }
        if (refs.distinct().size != refs.size) fail("search finds a message twice", "$refs")
        for (hit in hits) {
            val one = live[hit.handle.ref] ?: fail("search finds a message that is gone", "")
            if (one.full.box == MessageBox.DRAFT) fail("search finds a draft", say(one))
            if (hit.body.trim() != textOf(one.stored()).trim()) fail("search shows other text", say(one))
            if (typed !in hit.body && one.unread.isEmpty()) fail("search finds another message", say(one))
            if (one.isOldMoved) continue
            if (hit.chatKey != keyOf(one)) fail("search shows a message in another chat", say(one))
            if (isUserThere && expected(one).places == setOf(MessagePlace.BIN)) {
                fail("search finds a binned message", say(one))
            }
        }
        if (!isIndexClean || !complete || !isUserThere) continue
        for (one in all) {
            val isFindable =
                one.full.box != MessageBox.DRAFT && typed in textOf(one.stored()) && one.unread.isEmpty() &&
                    !one.isUnindexed && !one.isRereadDue && MessagePlace.BIN !in expected(one).places
            if (isFindable && one.ref !in refs) fail("search says it is complete and misses one", say(one))
        }
    }
    if (isWithdrawnDone) {
        for (name in oldNames + names.values) {
            if (found(name).first.isNotEmpty()) fail("a forgotten name is found", "")
        }
        val bytes =
            root
                .resolve("databases")
                .listFiles()
                .orEmpty()
                .filter { it.name.startsWith("derived") }
        for (file in bytes) {
            val text = String(file.readBytes(), Charsets.ISO_8859_1).lowercase()
            if ((oldNames + names.values).any { it in text }) fail("a forgotten name is in the file", file.name)
        }
    } else if (isIndexClean) {
        for ((sender, name) in indexedNames) {
            if (names[sender] != name) continue
            val (hits, complete) = found(name)
            val refs = hits.map { it.handle.ref }
            if (!complete) continue
            for (one in all) {
                val isReceived = one.full.box.isIncoming
                val isOf =
                    one.full.parties.any {
                        it.address.takeLast(10) == phoneSender(sender).takeLast(10) &&
                            (!isReceived || it.role == PartyRole.FROM)
                    }
                val isUnknown = one.unread.isNotEmpty() || one.isUnindexed || one.isRereadDue
                if (one.full.box == MessageBox.DRAFT || isUnknown) continue
                if (isOf && one.ref !in refs && MessagePlace.BIN !in expected(one).places) {
                    fail("a contact's name misses a message", say(one))
                }
                if (!isOf && one.ref in refs) fail("a contact's name finds another's message", say(one))
            }
        }
    }
}

internal suspend fun SequenceApp.checkRows() {
    val rows = access.derived { it.dao().allRows(0, Int.MAX_VALUE) } ?: return
    val at = rows.associateBy { MessageRef(it.kind, it.providerId) }
    if (at.size != rows.size) fail("two rows for one message", "")
    if (at.keys != live.keys) fail("rows and messages differ", "${at.keys - live.keys} ${live.keys - at.keys}")
    for ((ref, one) in live) {
        val row = at.getValue(ref)
        if (one.isOldMoved || one.isUnindexed) continue
        if (row.chatKey != keyOf(one)) fail("a row has another chat", say(one))
        val isReceived = one.full.box.isIncoming
        if (isReceived && one.unread.isEmpty() && hasCode(one.full) && !row.codeProtected) {
            fail("a code is not protected", say(one))
        }
    }
}

internal suspend fun SequenceApp.checkAlerted() {
    val rows = access.derived { it.dao().allRows(0, Int.MAX_VALUE) } ?: return
    for (row in rows.filter { it.codeAlerted }) {
        val one = live[MessageRef(row.kind, row.providerId)] ?: continue
        val copies = uids.filter { it.ident == one.uid.ident }
        // A row that was not written since is still of the message before.
        if (!isIndexClean || one.isUnindexed) continue
        if (copies.none { it.alerted } && one.unread.isEmpty()) fail("a code is taken as alerted", say(one))
    }
}

/** For a failure that is looked at: made-up content only. */
internal suspend fun SequenceApp.dump(): String {
    val lines = mutableListOf<String>()
    for (one in live.values) {
        val text = textOf(one.full).flat()
        lines += "LIVE ${say(one)} f${one.uid.family} ${one.full.box} date ${one.full.dateMs - phone.now}"
        lines += "  unread ${one.unread} old ${one.isOldMoved} unindexed ${one.isUnindexed} link ${one.isLinkDue}"
        lines += "  loose ${one.uid.isLoose} twin ${one.uid.isTwin} key ${keyOf(one).flat()} text $text"
    }
    for (place in MessagePlace.entries) {
        val chats = runCatching { toEnd(lists.chats(place)) }.getOrNull()
        lines += "LIST $place ${chats?.map { it.chatKey.flat() + "=" + it.newest.handle.ref }}"
    }
    access.derived { it.dao().allRows(0, Int.MAX_VALUE) }?.forEach {
        lines += "ROW ${it.kind}${it.providerId} ${it.chatKey.flat()} ${it.placement} held ${it.heldSeq}"
        lines += "  date ${it.listDateMs - phone.now} category ${it.category} code ${it.codeProtected}"
    }
    access.user { it.dao().notesById((1L..200L).toList()) }?.forEach {
        lines += "NOTE ${it.id} at ${it.kind}${it.providerId} star ${it.starredAt} archived ${it.archivedAt}"
        lines += "  binned ${it.binAt} of ${it.identicalCount} category ${it.correctedCategory}"
        lines += "  not spam ${it.notSpamAt} spam ${it.markedSpamAt} unmatched ${it.unmatchedSince}"
    }
    lines += "blocked $blocked trusted $trusted rules $spamRules words $wordRules now ${phone.now}"
    return lines.joinToString("\n") { "   $it" }
}

private fun String.flat() = replace('\n', '|')
