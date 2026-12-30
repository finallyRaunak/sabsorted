// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The rules of the lists said a second time, case by case.
@file:Suppress("LongMethod", "CyclomaticComplexMethod", "ComplexCondition", "MaxLineLength")

// Where the model lets a message be.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.isIncoming

internal val SHOWING_PLACES = setOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)

internal class Expected(
    val places: Set<MessagePlace>,
    /** Null when either may be. */
    val star: Boolean?,
    val isSure: Boolean,
)

internal suspend fun SequenceApp.expected(one: Live): Expected {
    val uid = one.uid
    val dec = uid.dec
    val family = uids.filter { it.isKinOf(uid) && it !== uid }
    // The note was made of all parts and one cannot be read now: not applied until it can.
    val isSetAside =
        one.unread.isNotEmpty() &&
            (uid.isNoteWhole != false || uid.mayBeNoteWhole || !uid.unreadThen.containsAll(one.unread))
    // The older note of an equal one takes no more than one of them: checkCopies counts.
    val isNear = family.any { it.ident != uid.ident }
    val mayBeShown =
        uid.mayHaveNoteOf.isNotEmpty() || isSetAside || one.isLinkDue || uid.isLoose || isNear ||
            (uid.isTwin && !uid.isAtDecidedPlace)
    val key = senderKeyOf(one)
    val isIncoming = one.full.box.isIncoming
    val code = hasCode(one.full)

    // A code whose text cannot be read now may still be where it was taken to before.
    val codeRead = hasCode(one.stored())

    val places = mutableSetOf<MessagePlace>()

    // Where it is with nothing of its own note.
    fun bySender(
        marked: Boolean,
        notSpamAt: Long?,
        base: Set<MessagePlace>,
    ): Set<MessagePlace> {
        if (key != null && key in blocked) return setOf(MessagePlace.BLOCKED)
        val rule = key?.let(spamRules::get)
        val byWord = isIncoming && wordRules.any { it in textOf(one.full) }
        return when {
            code -> base
            marked -> setOf(MessagePlace.SPAM) + if (one.unread.isEmpty() && !code) emptySet() else base
            (rule != null && key !in trusted && (notSpamAt == null || rule > notSpamAt)) -> base + MessagePlace.SPAM
            byWord && key !in trusted -> base + MessagePlace.SPAM
            else -> base
        }
    }
    val isMarked = dec.markedAt != null && (dec.notSpamAt == null || dec.markedAt!! > dec.notSpamAt!!)
    places +=
        when {
            dec.binned -> {
                setOf(MessagePlace.BIN)
            }

            else -> {
                val base =
                    when {
                        dec.archivedAt == null -> setOf(MessagePlace.INBOX)
                        dec.mayBeUnarchived -> SHOWING_PLACES
                        else -> setOf(MessagePlace.ARCHIVE)
                    }
                bySender(isMarked && isIncoming, dec.notSpamAt, base)
            }
        }
    if (mayBeShown || uid.isTwin) places += bySender(false, null, setOf(MessagePlace.INBOX))
    if (uid.isLoose) {
        // What waits from before a part could not be read may still hide it: documented.
        if (uid.everBinned) places += MessagePlace.BIN
        if (uid.everArchived) places += MessagePlace.ARCHIVE
        if (uid.everMarked && !codeRead) places += MessagePlace.SPAM
    }
    if (uid.isTwin) {
        val copies = uids.filter { it.ident == uid.ident }
        val now = live.values.count { it.uid.ident == uid.ident }
        // Which of equal ones a note is on is not to be told; how many are hidden is, in checkCopies.
        if (copies.any { it.everBinned } && now >= 1) places += MessagePlace.BIN
        if (copies.any { it.everArchived }) places += MessagePlace.ARCHIVE
        if (copies.any { it.everMarked } && !codeRead) places += MessagePlace.SPAM
    }
    uid.mayHaveNoteOf.forEach { other ->
        if (other.everBinned) places += MessagePlace.BIN
        if (other.everArchived) places += MessagePlace.ARCHIVE
        if (other.everMarked && !codeRead) places += MessagePlace.SPAM
    }
    val related = uids.filter { it.isKinOf(uid) } + uid.mayHaveNoteOf
    val star =
        when {
            related.none { it.everStarred } -> false
            mayBeShown || uid.isTwin -> null
            else -> dec.starred
        }
    return Expected(places, star, !mayBeShown && !uid.isTwin)
}
