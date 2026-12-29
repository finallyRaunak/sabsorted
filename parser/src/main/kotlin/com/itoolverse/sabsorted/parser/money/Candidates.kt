// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // The candidates and how they are found.

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

private const val NEAR = 8
private const val NEAR_FOR_SENT = 2

/** A word that may be a movement word, how far its amount may be, and which amounts it can take. */
internal class Candidate(
    val direction: MoneyDirection,
    val word: Match,
    val reach: Int = NEAR,
    /** Not counted when the sender is a phone number. */
    val bankOnly: Boolean = false,
    val takes: (Int) -> Boolean = { true },
)

/** Every word of the message that is read as a movement word, counted or not, in text order. */
internal fun candidates(text: MessageText): List<Candidate> {
    val cards = CARD_NOUNS.all(text).map { it.first }.toSet()
    val found = CandidateList(text)
    found.plain()
    found.placed()
    found.advertised()
    return found.all.filterNot { it.word.first in cards }.sortedBy { it.word.first }
}

private class CandidateList(
    private val text: MessageText,
) {
    val all = ArrayList<Candidate>()

    // Words that count wherever they stand.
    fun plain() {
        add(DEBIT_WORDS.all(text), MoneyDirection.DEBIT)
        add(BANK_DEBIT_WORDS.all(text), MoneyDirection.DEBIT, bankOnly = true)
        add(CREDIT_WORDS.all(text), MoneyDirection.CREDIT)
        add(SENT.all(text), MoneyDirection.DEBIT, reach = NEAR_FOR_SENT)
        add(besideAmount("dr"), MoneyDirection.DEBIT)
        add(besideAmount("cr"), MoneyDirection.CREDIT)
    }

    // Words that count only beside certain other words.
    fun placed() {
        val asked = WITHDRAWAL.all(text).filterNot { wordAt(it.last + 1) in NOT_WITHDRAWN }
        add(asked, MoneyDirection.DEBIT, bankOnly = true)
        add(MONEY_IN.all(text), MoneyDirection.CREDIT) { match, amount -> isDirectlyAfter(match, amount) }
        add(MONEY_OUT.all(text), MoneyDirection.DEBIT) { match, amount -> isDirectlyAfter(match, amount) }
        val from = FROM_YOUR.all(text).associate { sentence(it) to it.first }
        val taken = TAKEN.all(text).filter { (from[sentence(it)] ?: 0) > it.last }
        add(taken, MoneyDirection.DEBIT)
        val transfers = text.sentencesWith(TRANSFER)
        add(WENT_THROUGH.all(text).filter { sentence(it) in transfers }, MoneyDirection.DEBIT, bankOnly = true)
        val accounts = accountSentences(text)
        val came = CAME_IN.all(text).filter { sentence(it) in accounts && followsIn(text, it) }
        add(came, MoneyDirection.CREDIT, bankOnly = true)
    }

    // Words that adverts use too: none of them counts in a sentence that sells something.
    fun advertised() {
        val selling = text.sentencesWith(SELLING_TALK)
        val numbered = numberedSentences(text)
        val unrewarded = numbered - text.sentencesWith(REWARD_TALK)
        val adverts = selling + text.sentencesWith(PERCENTAGE) - unrewarded

        fun told(matches: List<Match>) = matches.filterNot { sentence(it) in adverts }

        // A percentage alone does not stop these.
        fun used(matches: List<Match>) = matches.filterNot { sentence(it) in selling }

        add(told(SPEND_WORDS.all(text)), MoneyDirection.DEBIT, bankOnly = true)
        add(told(TRANSACTION_OF.all(text)), MoneyDirection.DEBIT) { match, amount -> amount == match.last + 1 }
        val made = MAKE_A_PURCHASE.all(text).map { it.last }.toSet()
        val bought = PURCHASE.all(text).filterNot { wordAt(it.first - 1) in ADVERT_BEFORE || it.last in made }
        add(told(bought), MoneyDirection.DEBIT, bankOnly = true) { _, amount -> wordAt(amount - 1) in PURCHASE_LINKS }
        // `using your card for Rs 500` and `card use hua`.
        val cardAt = CARD.all(text).map { it.first }.toSet()
        val withCard = cardAt.map { text.words[it].sentence }.toSet()
        val using =
            USING.all(text).filter { match ->
                (match.last + 1..match.last + CARD_AFTER_USING + 1).any { it in cardAt }
            }
        val counted = using.filter { sentence(it) in unrewarded || sentence(it) !in selling }
        add(counted, MoneyDirection.DEBIT) { _, amount -> wordAt(amount - 1) == "for" }
        add(used(USED.all(text).filter { sentence(it) in withCard }), MoneyDirection.DEBIT)
    }

    private fun add(
        matches: List<Match>,
        direction: MoneyDirection,
        reach: Int = NEAR,
        bankOnly: Boolean = false,
        takes: ((Match, Int) -> Boolean)? = null,
    ) {
        for (match in matches) {
            val test: (Int) -> Boolean = { amount -> takes == null || takes(match, amount) }
            all.add(Candidate(direction, match, reach, bankOnly, test))
        }
    }

    // `500 Dr`, or `DR 500.00` where the amount has no marker of its own.
    private fun besideAmount(marker: String): List<Match> =
        text.words.indices
            .filter { index ->
                text.words[index].text == marker && (followsAmount(index) || leadsBareAmount(index))
            }.map { Match(it, it) }

    private fun followsAmount(index: Int): Boolean =
        index > 0 && text.words[index - 1].amount != null && text.between(index - 1, index).isBlank()

    private fun leadsBareAmount(index: Int): Boolean {
        val next = text.words.getOrNull(index + 1) ?: return false
        return next.amount != null &&
            next.text.all { it.isDigit() || it == ',' || it == '.' } &&
            next.sentence == text.words[index].sentence
    }

    private fun isDirectlyAfter(
        match: Match,
        amount: Int,
    ): Boolean = amount == match.last + 1 && text.between(match.last, amount).all { it == ' ' || it == ':' }

    private fun sentence(match: Match): Int = text.words[match.first].sentence

    private fun wordAt(index: Int): String? = text.words.getOrNull(index)?.text
}

// `me Rs 500 aa gaye`: the money came into something.
private fun followsIn(
    text: MessageText,
    match: Match,
): Boolean =
    (match.first - IN_REACH - 1 until match.first).any {
        val word = text.words.getOrNull(it)
        word != null && word.text in IN && word.sentence == text.words[match.first].sentence
    }

private fun MessageText.sentencesWith(entries: Phrases): Set<Int> =
    entries.all(this).map { words[it.first].sentence }.toSet()
