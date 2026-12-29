// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

private val CONJUNCTIONS = "or and या और ya aur".split(' ').map(TextFolding::fold).toSet()
private const val LIST_MARKS = ",/"

private fun MessageText.joinedToNext(at: Int): Boolean =
    between(at, at + 1).any { it in LIST_MARKS } ||
        words[at].text in CONJUNCTIONS ||
        words[at + 1].text in CONJUNCTIONS

/** Whether each word from [from] to [to] is joined to the next as the items of a list are. */
internal fun MessageText.isList(
    from: Int,
    to: Int,
): Boolean = words[from].sentence == words[to].sentence && (from until to).all { joinedToNext(it) }

/** Whether nothing but commas, slashes and words such as `or` stands between the words [left] and [right]. */
internal fun MessageText.onlyJoiners(
    left: Int,
    right: Int,
): Boolean {
    if (right <= left || words[left].sentence != words[right].sentence) return false
    val between = (left + 1 until right).all { words[it].text in CONJUNCTIONS }
    val marks = (left until right).all { at -> between(at, at + 1).all { it == ' ' || it in LIST_MARKS } }
    val joined = right > left + 1 || between(left, right).any { it in LIST_MARKS }
    return between && marks && joined
}
