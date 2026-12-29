// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding, not its result.

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText

/**
 * [word] is the movement word, [amount] the index of the amount word nearest to it that is not a balance or
 * limit. A [requested] one is only asked for: a code approves it, and nothing has moved yet.
 */
internal class Movement(
    val direction: MoneyDirection,
    val word: Match,
    val amount: Int,
    val requested: Boolean = false,
) {
    /** Null when nothing moved yet. */
    val moved: MoneyDirection? get() = direction.takeUnless { requested }
}

internal fun findMovement(
    text: MessageText,
    sender: SenderKind,
): Movement? {
    val candidates = candidates(text)
    if (candidates.isEmpty() || accountSentences(text).isEmpty()) return null
    val person = sender == SenderKind.PHONE_NUMBER
    val others = SentByOthers(text)
    val doubts = MovementDoubts(text, sender)
    val notMoved = balanceAmounts(text) + heldBalances(text) + limitAmounts(text) + zeroAmounts(text)
    val asked by lazy { CodeRequests(text) }
    var request: Movement? = null
    // Money that did move, told anywhere in the message, goes before what is only asked for.
    val moved =
        candidates.filterNot { person && it.bankOnly }.firstNotNullOfOrNull { candidate ->
            val direction = others.direction(candidate)
            val counts = direction != null && !doubts.stops(candidate.word)
            val amount = if (counts) nearestAmount(text, candidate, notMoved) else null
            val found = amount?.let { Movement(direction!!, candidate.word, it, asked.isAsked(candidate.word)) }
            if (found?.requested == true && request == null) request = found
            found?.takeUnless { it.requested }
        }
    return moved ?: request
}

/** An amount of 0 is never what a message or a bill is about. */
internal fun zeroAmounts(text: MessageText): Set<Int> =
    text.words.indices
        .filter { text.words[it].amount?.paise == 0L }
        .toSet()

/** A movement word with an amount within 8 words, counted or not: step 21 and ALERT-4 ask for it. */
internal fun hasMovementWording(text: MessageText): Boolean =
    candidates(text).any { nearestAmount(text, it, emptySet()) != null }

// Looks outwards from the movement word, the earlier side first, in its own sentence before any other.
private fun nearestAmount(
    text: MessageText,
    candidate: Candidate,
    notMoved: Set<Int>,
): Int? {
    fun nearest(ownSentence: Boolean): Int? =
        (0..candidate.reach).firstNotNullOfOrNull { gap ->
            listOf(candidate.word.first - gap - 1, candidate.word.last + gap + 1).firstOrNull {
                val word = text.words.getOrNull(it)
                word?.amount != null &&
                    (!ownSentence || word.sentence == text.words[candidate.word.first].sentence) &&
                    it !in notMoved &&
                    candidate.takes(it)
            }
        }
    return nearest(ownSentence = true) ?: nearest(ownSentence = false)
}
