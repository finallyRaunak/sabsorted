// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.wordsBetween

/** The words around [first] to [last] that no comma and no sentence end parts from them. */
internal fun MessageText.clause(
    first: Int,
    last: Int = first,
): IntRange {
    fun joined(left: Int) = words[left].sentence == words[left + 1].sentence && ',' !in between(left, left + 1)
    var from = first
    while (from > 0 && joined(from - 1)) from--
    var to = last
    while (to + 1 < words.size && joined(to)) to++
    return from..to
}

/** Whether the word at [index] is the first of its line. */
internal fun MessageText.startsLine(index: Int): Boolean = words[index].start.let { it == 0 || cased[it - 1] == '\n' }

// [sorted] is in text order and not empty, so only the neighbours of [index] need a look.
internal fun nearest(
    sorted: List<Match>,
    index: Int,
): Match {
    val found = sorted.binarySearchBy(index) { it.first }
    val after = if (found >= 0) found else -found - 1
    val around = listOfNotNull(sorted.getOrNull(after - 1), sorted.getOrNull(after))
    return around.minBy { wordsBetween(Match(index, index), it) }
}
