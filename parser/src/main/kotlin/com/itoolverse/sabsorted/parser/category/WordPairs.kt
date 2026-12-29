// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.wordsBetween

private const val QUOTED_REACH = 8

/** Two matches that decide together: a thing, and what is said of it. */
internal class WordPair(
    val thing: Match,
    val state: Match,
) {
    val apart: Int = wordsBetween(thing, state)
}

/** The nearest pair. Both lists are in text order, so only the neighbours of each thing need a look. */
internal fun nearestPair(
    things: List<Match>,
    states: List<Match>,
): WordPair? {
    var best: WordPair? = null
    for (thing in things) {
        val found = states.binarySearchBy(thing.first) { it.first }
        val after = if (found >= 0) found else -found - 1
        for (at in after - 1..after) {
            val pair = states.getOrNull(at)?.let { WordPair(thing, it) } ?: continue
            if (best == null || pair.apart < best.apart) best = pair
        }
    }
    return best
}

/** The words to show for a pair: both when they read as one quote, else the second alone. */
internal fun quoted(
    text: MessageText,
    pair: WordPair,
): Match {
    val first = minOf(pair.thing.first, pair.state.first)
    val last = maxOf(pair.thing.last, pair.state.last)
    val together = pair.apart <= QUOTED_REACH && text.words[first].sentence == text.words[last].sentence
    return if (together) Match(first, last) else pair.state
}

/** `in order to` names no order. */
internal fun isPurpose(
    text: MessageText,
    match: Match,
): Boolean =
    text.words[match.first].text == "order" &&
        text.words.getOrNull(match.first - 1)?.text == "in" &&
        text.words.getOrNull(match.last + 1)?.text == "to"
