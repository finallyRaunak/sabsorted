// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding, not its result.

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

/** [word] is the movement word, [amount] the index of the amount word nearest to it that is not a balance or limit. */
internal class Movement(
    val direction: MoneyDirection,
    val word: Match,
    val amount: Int,
)

private const val NEAR = 8
private const val NEAR_FOR_SENT = 2

private val DEBIT_WORDS =
    Phrases(
        "debited",
        "spent",
        "withdrawn",
        "deducted",
        "paid",
        "transferred",
        "swiped",
        "charged",
        "डेबिट",
        "debit {hua}",
        "debit ho {gaya}",
        "कट{past}",
        "कट {gaya}",
        "kata",
        "kati",
        "kate hain",
        "kat {gaya}",
        "निकाल{past}",
        "nikal{past}",
        "nikaal{past}",
        "भेज{past}",
        "bhej{past}",
        "भुगतान किया",
        "भुगतान {hua}",
    )
private val CREDIT_WORDS =
    Phrases(
        "credited",
        "received",
        "deposited",
        "क्रेडिट",
        "credit {hua}",
        "credit ho {gaya}",
        "जमा",
        "jama",
        "प्राप्त",
        "मिल{past}",
        "mila",
        "mili",
        "mile hain",
    )
private val SENT = Phrases("sent")
private val SENT_BY_SOMEONE = Phrases("भेज{past}", "bhej{past}")

// `क्रेडिट कार्ड` names a card and moves nothing.
private val CARD_NOUNS = Phrases("डेबिट कार्ड", "क्रेडिट कार्ड", "क्रेडिट लिमिट", "क्रेडिट स्कोर")

/** A word that may be a movement word, and how far its amount may be. */
private class Candidate(
    val direction: MoneyDirection,
    val word: Match,
    val reach: Int,
)

internal fun findMovement(
    text: MessageText,
    sender: SenderKind,
): Movement? {
    val candidates = candidates(text)
    if (candidates.isEmpty() || !hasAccountWord(text)) return null
    val doubts = MovementDoubts(text, sender)
    val notMoved = balanceAmounts(text) + limitAmounts(text)
    return candidates.firstNotNullOfOrNull { candidate ->
        val amount = if (doubts.stops(candidate.word)) null else nearestAmount(text, candidate, notMoved)
        amount?.let { Movement(candidate.direction, candidate.word, it) }
    }
}

/** A movement word with an amount within 8 words, counted or not: step 21 and ALERT-4 ask for it. */
internal fun hasMovementWording(text: MessageText): Boolean =
    candidates(text).any { nearestAmount(text, it, emptySet()) != null }

private fun candidates(text: MessageText): List<Candidate> {
    val cards = CARD_NOUNS.all(text).map { it.first }.toSet()
    val found = ArrayList<Candidate>()

    fun add(
        matches: List<Match>,
        direction: MoneyDirection,
        reach: Int = NEAR,
    ) = matches.filterNot { it.first in cards }.forEach { found.add(Candidate(direction, it, reach)) }

    add(DEBIT_WORDS.all(text).filterNot { isSentByAnother(text, it) }, MoneyDirection.DEBIT)
    add(CREDIT_WORDS.all(text), MoneyDirection.CREDIT)
    add(SENT.all(text), MoneyDirection.DEBIT, NEAR_FOR_SENT)
    add(afterAmount(text, "dr"), MoneyDirection.DEBIT)
    add(afterAmount(text, "cr"), MoneyDirection.CREDIT)
    return found.sortedBy { it.word.first }
}

// `Imran ne bheje`: the money came from him. `aap ne bheje` is the reader's own.
private fun isSentByAnother(
    text: MessageText,
    match: Match,
): Boolean {
    val before = text.words.getOrNull(match.first - 1)?.text
    val byName = before == "ne" || before == "ने"
    val own =
        text.words
            .getOrNull(match.first - 2)
            ?.text
            .let { it == "aap" || it == "आप" }
    return byName && !own && SENT_BY_SOMEONE.at(text, match.first) != null
}

private fun afterAmount(
    text: MessageText,
    marker: String,
): List<Match> =
    text.words.indices
        .filter { index ->
            index > 0 &&
                text.words[index].text == marker &&
                text.words[index - 1].amount != null &&
                text.between(index - 1, index).isBlank()
        }.map { Match(it, it) }

// Looks outwards from the movement word, the earlier side first.
private fun nearestAmount(
    text: MessageText,
    candidate: Candidate,
    notMoved: Set<Int>,
): Int? =
    (0..candidate.reach).firstNotNullOfOrNull { gap ->
        listOf(candidate.word.first - gap - 1, candidate.word.last + gap + 1)
            .firstOrNull { text.words.getOrNull(it)?.amount != null && it !in notMoved }
    }
