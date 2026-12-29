// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

private val CONJUNCTIONS = "or and या और ya aur".split(' ').map(TextFolding::fold).toSet()
private const val LIST_MARKS = ",/"

// After one of these, commas join a list.
private val PLURALS = "codes otps".split(' ').toSet()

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

/** Whether nothing but slashes, words such as `or` and, with [commas], commas stands between two words. */
internal fun MessageText.onlyJoiners(
    left: Int,
    right: Int,
    commas: Boolean,
): Boolean {
    val allowed = if (commas) LIST_MARKS else "/"
    if (right <= left || words[left].sentence != words[right].sentence) return false
    val between = (left + 1 until right).all { words[it].text in CONJUNCTIONS }
    val marks = (left until right).all { at -> between(at, at + 1).all { it == ' ' || it in allowed } }
    val joined = right > left + 1 || between(left, right).any { it in allowed }
    return between && marks && joined
}

// A list goes on through `and`, `or` and `/`, and through commas after a plural.
internal fun MessageText.withListed(
    numbers: List<Candidate>,
    paired: Set<Candidate>,
    weak: WeakNumbers,
): List<Candidate> {
    val taken = BooleanArray(numbers.size) { numbers[it] in paired }
    // A list adds no number that the message would have to state.
    val offerable = BooleanArray(numbers.size) { !weak.needsStatement(numbers[it]) }
    for (at in 1 until numbers.size) {
        taken[at] = taken[at] || (taken[at - 1] && listed(numbers[at - 1], numbers[at]) && offerable[at])
    }
    for (at in numbers.size - 2 downTo 0) {
        taken[at] = taken[at] || (taken[at + 1] && listed(numbers[at], numbers[at + 1]) && offerable[at])
    }
    return numbers.filterIndexed { at, _ -> taken[at] }
}

private fun MessageText.listed(
    left: Candidate,
    right: Candidate,
): Boolean {
    val sentence = words[left.first].sentence
    val plural =
        (left.first - 1 downTo 0)
            .asSequence()
            .takeWhile { words[it].sentence == sentence }
            .any { words[it].text in PLURALS }
    return onlyJoiners(left.last, right.first, commas = plural)
}
