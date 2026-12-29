// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for what it does with pairs.

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.wordsBetween

/** Two matches that decide together: a thing, and what is said of it. */
internal class WordPair(
    val thing: Match,
    val state: Match,
) {
    val apart: Int = wordsBetween(thing, state)
}

/**
 * The nearest pair that [accept] takes. Both lists are in text order, so only the neighbours of each
 * thing need a look.
 */
internal fun nearestPair(
    things: List<Match>,
    states: List<Match>,
    accept: (WordPair) -> Boolean = { true },
): WordPair? {
    var best: WordPair? = null
    for (thing in things) {
        val found = states.binarySearchBy(thing.first) { it.first }
        val after = if (found >= 0) found else -found - 1
        for (at in after - 1..after) {
            val pair = states.getOrNull(at)?.let { WordPair(thing, it) } ?: continue
            if ((best == null || pair.apart < best.apart) && accept(pair)) best = pair
        }
    }
    return best
}

internal fun sameSentence(
    text: MessageText,
    pair: WordPair,
): Boolean = text.words[pair.thing.first].sentence == text.words[pair.state.first].sentence

/** The words to show for a pair: from one to the other in one sentence, else the second alone. */
internal fun quoted(
    text: MessageText,
    pair: WordPair,
): Match {
    val first = minOf(pair.thing.first, pair.state.first)
    val last = maxOf(pair.thing.last, pair.state.last)
    return if (sameSentence(text, pair)) Match(first, last) else pair.state
}

/** `in order to` and `law and order` name no order. */
internal fun isNoOrder(
    text: MessageText,
    match: Match,
): Boolean {
    fun word(at: Int) = text.words.getOrNull(at)?.text
    val purpose = word(match.first - 1) == "in" && word(match.last + 1) == "to"
    val law = word(match.first - 1) == "and" && word(match.first - 2) == "law"
    return word(match.first) == "order" && (purpose || law)
}
