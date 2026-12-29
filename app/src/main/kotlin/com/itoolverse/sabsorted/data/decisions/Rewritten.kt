// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

/** Where a row that is written anew goes, and the `held_seq` to write with it. */
class Rewritten(
    val effect: Effect,
    val heldSeq: Long,
)

/**
 * For a row that is written anew, by the writer of pages. [oldHeldSeq] is the `held_seq` of the row it
 * replaces, 0 for a new message, for one sorted for the first time and for another message at the same id.
 * The `held_seq` of [row] is not read. A result that shows holds the row against every sender rule of now.
 */
fun placeRewritten(
    row: MessageRow,
    oldHeldSeq: Long,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot,
): Rewritten {
    val effect = placeHeld(row, oldHeldSeq, note, decisions)
    return Rewritten(effect, if (effect.placement == MessagePlace.SPAM) oldHeldSeq else decisions.lastChange)
}
