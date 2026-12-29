// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a list shows of a message besides where: its star, its category and what rule holds it in Spam.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Reason

internal class Shown(
    val isStarred: Boolean,
    val category: String?,
    /** "SENDER" or "WORDS" when a spam rule alone holds it in Spam, else null. */
    val heldBy: String?,
) {
    fun withoutCategory() = Shown(isStarred, null, heldBy)
}

/** Where a message belongs and what it shows there. */
internal class Expected(
    val place: MessagePlace,
    val shown: Shown,
)

/** "INBOX s12 star=0 cat=MONEY held=-". A message without a row shows none of the three. */
internal fun shownLine(
    place: MessagePlace,
    ref: MessageRef,
    shown: Shown?,
) = "${place.name} ${ref.short()} star=${if (shown?.isStarred == true) 1 else 0} " +
    "cat=${shown?.category ?: "-"} held=${shown?.heldBy ?: "-"}"

/** [senders] are the keys that a standing sender rule names. */
internal class HeldBy(
    private val senders: Set<String>,
) {
    /** [note] is the row's own. A mark of the message itself is not a rule's hold. */
    fun shown(
        row: MessageRow,
        note: MessageDecisionRow?,
    ): Shown {
        val isHeld = row.placement == MessagePlace.SPAM && row.reason == Reason.USER_SPAM_RULE
        val rule = if (row.senderKey in senders) SpamRuleType.SENDER else SpamRuleType.WORDS
        return Shown(note?.starredAt != null, row.category?.name, rule.name.takeIf { isHeld })
    }

    companion object {
        /** Null when user.db cannot be read. */
        suspend fun of(databases: DatabaseAccess): HeldBy? =
            databases.user { user ->
                val rules = user.dao().spamRules()
                HeldBy(
                    rules
                        .filter { it.removedAt == null && it.ruleType == SpamRuleType.SENDER }
                        .mapTo(HashSet()) { it.value },
                )
            }
    }
}
