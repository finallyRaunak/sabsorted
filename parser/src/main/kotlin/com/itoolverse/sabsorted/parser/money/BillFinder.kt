// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding, not its result.

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.BillKind
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.RelativeDay
import com.itoolverse.sabsorted.parser.text.wordsBetween
import java.time.LocalDate

internal class Bill(
    val kind: BillKind,
    val billWord: Match,
    val dueWord: Match,
    val amount: Int?,
    val dueDate: LocalDate?,
)

private const val DATE_REACH = 8
private const val OFFER_REACH = 4
private const val CARD_REACH = 3

// `loan of Rs 5,00,000 is waiting for you`.
private const val LOAN_REACH = 8

// `बिल बन गया है 2 दिसंबर`: the day it was made stands this close after.
private const val MADE_REACH = 2

/** A due date, the due word it stands next to and the word where it starts. */
private class Dated(
    val date: LocalDate,
    val due: Match,
    val at: Int,
)

private class BillWord(
    val kind: BillKind,
    val word: Match,
)

internal fun findBill(
    text: MessageText,
    sender: SenderKind,
    dates: List<DateHit>,
): Bill? {
    val billWords = if (AT_THE_DOOR.isIn(text) || isLoanOffer(text)) emptyList() else billWords(text)
    val dueWords = if (billWords.isEmpty()) emptyList() else dueWords(text, sender)
    val hasValue = dates.isNotEmpty() || text.words.any { it.amount != null }
    if (dueWords.isEmpty() || !hasValue) return null
    val amount = billAmount(text, dueWords)
    val date = dueDate(text, dates, dueWords)
    val dueWord = amount?.second ?: date?.due ?: dueWords.first()
    val billWord = billWords.minBy { wordsBetween(it.word, dueWord) }
    val bill = Bill(kindOf(text, billWord), billWord.word, dueWord, amount?.first, date?.date)
    return bill.takeUnless { isAdvertised(text, date) }
}

private fun isLoanOffer(text: MessageText): Boolean {
    val forYou = FOR_YOU.all(text).map { it.first }.toSet()
    return LOAN_UP_TO.isIn(text) ||
        LOAN_OF.all(text).any { loan ->
            (loan.last + 1..loan.last + LOAN_REACH + 1).any {
                it in forYou && text.words[it].sentence == text.words[loan.first].sentence
            }
        }
}

// An advert stops a dated bill only when it leads the sentence that asks: `Apply now for a loan, first EMI due`.
private fun isAdvertised(
    text: MessageText,
    date: Dated?,
): Boolean {
    val adverts = ADVERT.all(text)
    if (date == null) return adverts.isNotEmpty()
    val asked = text.words[date.due.first].sentence
    return adverts.any {
        text.words[it.first].sentence == asked && it.first < date.due.first && it.first < date.at
    }
}

private fun billWords(text: MessageText): List<BillWord> {
    val found = BILL_WORDS.flatMap { (kind, words) -> words.all(text).map { BillWord(kind, it) } }
    val owed = OWED.all(text).map { it.first }.toSet()
    val cards =
        HINDI_CARD
            .all(text)
            .filter { card -> (card.first - CARD_REACH - 1..card.last + CARD_REACH + 1).any { it in owed } }
            .map { BillWord(BillKind.CARD, it) }
    return found + cards
}

private fun dueWords(
    text: MessageText,
    sender: SenderKind,
): List<Match> {
    val offers = OFFER_WORDS.all(text).map { it.first }.toSet()
    val over =
        if (sender == SenderKind.PHONE_NUMBER) ALREADY_OVER.all(text).map { it.first }.toSet() else emptySet()
    return DUE_WORDS.all(text).filterNot { due ->
        val dueTo = due.first == due.last && text.words.getOrNull(due.last + 1)?.text == "to"
        val nearOffer = (due.first - OFFER_REACH - 1..due.last + OFFER_REACH + 1).any { it in offers }
        val offerEnds = nearOffer && EXPIRY_WORDS.at(text, due.first) != null
        val nothing = text.words[due.first].text in DUE_NOUNS && saysNone(text, due.first - 1)
        (dueTo && text.words[due.first].text == "due") || offerEnds || nothing || due.first in over
    }
}

// `no due` owes nothing; `no.` is short for number.
private fun saysNone(
    text: MessageText,
    index: Int,
): Boolean {
    val word = text.words.getOrNull(index)?.text
    return word in NOTHING && !(word == "no" && '.' in text.between(index, index + 1))
}

// A word that says the bill was made gives the date only when no other due word has one.
private fun dueDate(
    text: MessageText,
    dates: List<DateHit>,
    dueWords: List<Match>,
): Dated? {
    val stated = dates.filterNot { isWhenMade(text, it) }
    val asking = dueWords.filter { MADE_WORDS.at(text, it.first) == null }
    val made = MADE_WORDS.all(text).map { it.last }.toSet()
    val others =
        stated.filterNot { hit -> (hit.words.first - MADE_REACH - 1 until hit.words.first).any { it in made } }
    return date(others, asking) ?: date(stated, dueWords)
}

// `generated on 1 Dec`, `dated 01-12-26`.
private fun isWhenMade(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val before = text.words.getOrNull(hit.words.first - 1)?.text
    val twoBefore = text.words.getOrNull(hit.words.first - 2)?.text
    return before == "dated" || (before == "on" && twoBefore == "generated")
}

private fun date(
    dates: List<DateHit>,
    dueWords: List<Match>,
): Dated? {
    if (dueWords.isEmpty()) return null
    val dueAt = dueWords.sortedBy { it.first }
    return dates
        .map { hit ->
            val at = Match(hit.words.first, hit.words.last)
            val due = nearest(dueAt, at.first)
            // `कल` next to due words is the day after arrival (RULE-36).
            val day = if (hit.relative == RelativeDay.KAL) hit.date.plusDays(1) else hit.date
            Dated(day, due, at.first) to wordsBetween(at, due)
        }.filter { it.second <= DATE_REACH }
        .minByOrNull { it.second }
        ?.first
}

// `card bill` is the card's, though `bill` is the word nearest the due word.
private fun kindOf(
    text: MessageText,
    billWord: BillWord,
): BillKind {
    val before = text.words.getOrNull(billWord.word.first - 1)?.text
    val card = before == "card" || before == "कार्ड"
    return if (billWord.kind == BillKind.BILL && card) BillKind.CARD else billWord.kind
}
