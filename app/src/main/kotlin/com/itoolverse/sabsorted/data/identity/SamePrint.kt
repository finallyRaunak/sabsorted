// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Whether a stored exact print is of a message as it is read now. A part of a picture message can be
// unreadable for a while, which gives the same message another print.

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart

/** Up to this many parts, every choice of unread ones is tried; above it, all of them and each alone. */
private const val EVERY_CHOICE_UP_TO = 8

/**
 * True when [print] is the exact print of [message], or was before some of its parts could be read: kind, id,
 * date, addresses, subject and every other part then agree. It is not true the other way round, for a part that
 * was read then and is not now, as nothing kept can tell that message from another. A print made while other
 * numbers were this phone's is of the message too.
 */
fun isPrintOf(
    print: String,
    message: StoredMessage,
    ownNumbers: OwnNumbers,
): Boolean {
    fun isIts(reading: StoredMessage) = isExactPrintOf(print, reading, ownNumbers)
    return isIts(message) || (message.ref.kind == MessageKind.MMS && message.withPartsUnread().any(::isIts))
}

/** [isPrintOf] for the message as it is read now, with no part taken as unread. */
internal fun isExactPrintOf(
    print: String,
    message: StoredMessage,
    ownNumbers: OwnNumbers,
): Boolean =
    // Nothing of an SMS hangs on this phone's numbers.
    if (message.ref.kind == MessageKind.SMS) {
        exactPrintOf(message, ownNumbers) == print
    } else {
        ownNumbers.setsFor(message).any { exactPrintOf(message, it) == print }
    }

/** Whether a part of it could not be read. */
internal fun StoredMessage.isPartUnread(): Boolean = parts.any { it.text == null && it.sha256 == null }

/** A text of the message that may hold anything, a code too. */
internal val StoredPart.isUnreadText get() = mimeType(this) == TEXT_TYPE && text == null && sha256 == null

/** A message with an unread part and this date may be the one that was read in full: nothing tells. */
internal fun StoredMessage.mayBeUnread(dateMs: Long): Boolean = this.dateMs == dateMs && isPartUnread()

private fun StoredMessage.withPartsUnread(): Sequence<StoredMessage> {
    // The layout is never read from a file.
    val readable = parts.filter { (it.text != null || it.sha256 != null) && !it.isLayout }.map { it.index }
    val choices =
        if (readable.size <= EVERY_CHOICE_UP_TO) {
            (1 until (1 shl readable.size)).asSequence().map { choice ->
                readable.filterIndexed { bit, _ -> choice and (1 shl bit) != 0 }.toSet()
            }
        } else {
            sequenceOf(readable.toSet()) + readable.asSequence().map { setOf(it) }
        }
    return choices.map { unread -> withParts(parts.map { if (it.index in unread) it.unread() else it }) }
}

internal val StoredPart.isLayout get() = mimeType(this) == LAYOUT_TYPE

// As the store gives a part whose bytes it could not read.
private fun StoredPart.unread() = StoredPart(index, contentType, null, 0, null)

private fun StoredMessage.withParts(parts: List<StoredPart>) =
    StoredMessage(ref, box, this.parties, body, dateMs, dateSentMs, isRead, subId, threadId, subject, parts, notice)
