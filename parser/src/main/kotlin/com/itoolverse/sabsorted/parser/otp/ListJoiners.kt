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

// `UPI`, `net banking`: what may name the last item of a list.
private const val QUALIFIERS = 2

/**
 * Whether the words from [from] to [to] read as one list: each joined to the next, except that up
 * to two words without a digit may stand between the last joiner and [to].
 */
internal fun MessageText.isList(
    from: Int,
    to: Int,
): Boolean {
    if (words[from].sentence != words[to].sentence) return false
    var joined = from
    while (joined < to && joinedToNext(joined)) joined++
    val named = joined > from && to - joined <= QUALIFIERS
    return joined == to || (named && (joined until to).none { at -> words[at].text.any(Char::isDigit) })
}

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
