// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What of a picture message can be compared when not all of it can be read. A print says only whether all is
// the same, so each field and part has a digest of its own as well.

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart

// None of these is a character of a digest.
private const val FIELD_MARK = ","
private const val PART_MARK = ":"

// An empty text: it is compared like any content, and tells nothing about which message this is.
private const val EMPTY_TEXT = "="

/**
 * A digest of each thing of a picture message that can be compared one by one: who it is with, its subject, and
 * each of its parts, empty for one that could not be read. Null for an SMS, which is read whole or not at all.
 */
internal fun contentPrintsOf(
    message: StoredMessage,
    ownNumbers: OwnNumbers,
): String? {
    if (message.ref.kind != MessageKind.MMS) return null
    val parties =
        digest {
            list(exactParties(message, ownNumbers)) {
                text(it.role.name)
                text(it.address)
            }
        }
    val subject =
        digest {
            text(message.subject)
            text(message.notice?.transactionId)
            text(message.notice?.contentLocation)
            number(message.notice?.size)
        }
    val parts =
        message.parts.filterNot { it.isLayout }.sortedWith(PART_ORDER).map { part ->
            val content =
                if (part.text == null && part.sha256 == null) {
                    ""
                } else if (part.text?.isEmpty() == true) {
                    EMPTY_TEXT
                } else {
                    digest {
                        text(part.text)
                        number(part.byteLength)
                        text(part.sha256)
                    }
                }
            typeDigest(mimeType(part)) + PART_MARK + content
        }
    return (listOf(parties, subject) + parts).joinToString(FIELD_MARK)
}

private fun typeDigest(mimeType: String) = digest { text(mimeType) }

private val UNREAD_TEXT_PART = typeDigest(TEXT_TYPE) + PART_MARK

private fun partsOf(contentPrints: String?) = contentPrints?.split(FIELD_MARK)?.drop(2).orEmpty()

/** Whether a part could not be read of the message that [contentPrints] was made of. */
internal fun hasUnreadPart(contentPrints: String?) = partsOf(contentPrints).any { it.endsWith(PART_MARK) }

/** [StoredPart.isUnreadText], as [contentPrints] tells it. */
internal fun hasUnreadText(contentPrints: String?) = UNREAD_TEXT_PART in partsOf(contentPrints)

/** What can be told of a message with an unread part and the one a row was made of. */
internal enum class Likeness {
    /** All that can be read agrees, and that is more than who it is with. */
    SAME,

    /** Nothing contradicts, and nothing but who it is with could be compared. */
    UNTOLD,

    /** Something that can be read is not as it was. */
    OTHER,
}

/** [stored] is what [contentPrintsOf] gave for the message of a row with the date and direction of [message]. */
internal fun likenessOf(
    stored: String?,
    message: StoredMessage,
    ownNumbers: OwnNumbers,
): Likeness {
    if (stored == null) return Likeness.UNTOLD
    val kept = stored.split(FIELD_MARK)
    val found =
        ownNumbers.setsFor(message).map { own ->
            val now = contentPrintsOf(message, own)?.split(FIELD_MARK)
            if (now == null) Likeness.OTHER else compared(kept, now, message)
        }
    // Made while other numbers were this phone's, it is of the message too: the best of them counts.
    return found.minByOrNull { it.ordinal } ?: Likeness.OTHER
}

private fun compared(
    kept: List<String>,
    now: List<String>,
    message: StoredMessage,
): Likeness {
    if (now.size != kept.size || now[0] != kept[0] || now[1] != kept[1]) return Likeness.OTHER
    var isContent = !message.subject.isNullOrEmpty()
    val isAgreed =
        kept.drop(2).zip(now.drop(2)).all { (old, new) ->
            val (oldType, oldContent) = old.split(PART_MARK)
            val (newType, newContent) = new.split(PART_MARK)
            val isKnownBoth = oldContent.isNotEmpty() && newContent.isNotEmpty()
            isContent = isContent || (isKnownBoth && newContent != EMPTY_TEXT)
            oldType == newType && (!isKnownBoth || oldContent == newContent)
        }
    return when {
        !isAgreed -> Likeness.OTHER
        isContent -> Likeness.SAME
        else -> Likeness.UNTOLD
    }
}

private fun digest(fields: Print.() -> Unit): String = Print().apply(fields).done()
