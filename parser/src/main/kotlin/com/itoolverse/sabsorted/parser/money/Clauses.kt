// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.MessageText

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
