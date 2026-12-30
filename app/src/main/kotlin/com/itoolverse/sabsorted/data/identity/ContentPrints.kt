// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What of a picture message can be compared when not all of it can be read. A print says only whether all is
// the same, so each field and part has a digest of its own as well.

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage

// Neither is a character of a digest.
private const val FIELD_MARK = ","
private const val PART_MARK = ":"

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
                } else {
                    digest {
                        text(part.text)
                        number(part.byteLength)
                        text(part.sha256)
                    }
                }
            digest { text(part.contentType) } + PART_MARK + content
        }
    return (listOf(parties, subject) + parts).joinToString(FIELD_MARK)
}

/**
 * Whether [message], some of whose parts cannot be read now, may be the one [stored] was made of: everything that
 * can be read agrees, and that is more than who it is with. False where nothing but that is left to compare.
 */
internal fun isAllReadableOf(
    stored: String?,
    message: StoredMessage,
    ownNumbers: OwnNumbers,
): Boolean {
    if (stored == null || !message.isPartUnread()) return false
    val kept = stored.split(FIELD_MARK)
    return ownNumbers.setsFor(message).any { own ->
        val now = contentPrintsOf(message, own)?.split(FIELD_MARK)
        now != null && now.size == kept.size && now[0] == kept[0] && now[1] == kept[1] && partsAgree(kept, now, message)
    }
}

private fun partsAgree(
    kept: List<String>,
    now: List<String>,
    message: StoredMessage,
): Boolean {
    var compared = message.subject != null
    val agree =
        kept.drop(2).zip(now.drop(2)).all { (old, new) ->
            val (oldType, oldContent) = old.split(PART_MARK)
            val (newType, newContent) = new.split(PART_MARK)
            val isKnownBoth = oldContent.isNotEmpty() && newContent.isNotEmpty()
            compared = compared || isKnownBoth
            oldType == newType && (!isKnownBoth || oldContent == newContent)
        }
    return agree && compared
}

private fun digest(fields: Print.() -> Unit): String = Print().apply(fields).done()
