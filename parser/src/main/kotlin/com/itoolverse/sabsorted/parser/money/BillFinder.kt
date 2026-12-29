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
import com.itoolverse.sabsorted.parser.text.wordsBetween
import java.time.LocalDate

internal class Bill(
    val kind: BillKind,
    val billWord: Match,
    val dueWord: Match,
    val amount: Int?,
    val dueDate: LocalDate?,
)

private const val OFFER_REACH = 4
private const val CARD_REACH = 3

// `loan of Rs 5,00,000 is waiting for you`.
private const val LOAN_REACH = 8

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
    val asked = billAmount(text, dueWords)
    val owed = asked?.first?.takeUnless { it in zeroAmounts(text) }
    val date = dueDate(text, dates, dueWords)
    val dueWord = asked?.second ?: date?.due ?: dueWords.first()
    val billWord = billWords.minBy { wordsBetween(it.word, dueWord) }
    val bill = Bill(kindOf(text, billWord), billWord.word, dueWord, owed, date?.date)
    return bill.takeUnless { isAdvertised(text, date, dueWord, owed) }
}

private fun isLoanOffer(text: MessageText): Boolean {
    val forYou = FOR_YOU.all(text).map { it.first }.toSet()
    return LOAN_OF.all(text).any { loan ->
        (loan.last + 1..loan.last + LOAN_REACH + 1).any {
            it in forYou && text.words[it].sentence == text.words[loan.first].sentence
        }
    }
}

// An advert stops a dated bill only when it leads the sentence that asks: `Apply now for a loan, first EMI due`.
// An undated bill is also left standing when the sentence that asks calls it the reader's own and states its
// amount, and the advert comes in a later sentence.
private fun isAdvertised(
    text: MessageText,
    date: Dated?,
    dueWord: Match,
    owed: Int?,
): Boolean {
    val adverts = ADVERT.all(text)
    if (date == null) {
        val asking = text.words[dueWord.first].sentence
        val own = OWN_BILL.all(text).any { text.words[it.first].sentence == asking }
        val stated = owed != null && text.words[owed].sentence == asking
        return adverts.any { !own || !stated || text.words[it.first].sentence <= asking }
    }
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
    val done = text.words.any { it.text in WENT_WELL }
    return DUE_WORDS.all(text).filterNot { due ->
        val dueTo = due.first == due.last && text.words.getOrNull(due.last + 1)?.text == "to"
        val nearOffer = (due.first - OFFER_REACH - 1..due.last + OFFER_REACH + 1).any { it in offers }
        val offerEnds = nearOffer && EXPIRY_WORDS.at(text, due.first) != null
        val nothing = text.words[due.first].text in DUE_NOUNS && saysNone(text, due.first - 1)
        (dueTo && text.words[due.first].text == "due") || offerEnds || nothing || due.first in over ||
            isDenied(text, due) || isUpTo(text, due.first) || (done && VALIDITY_WORDS.at(text, due.first) != null) ||
            isSaidInPassing(text, due, sender)
    }
}

private fun isDenied(
    text: MessageText,
    due: Match,
): Boolean {
    val denying = due.last + 1
    val denied = text.words[due.first].text in DENIED_AFTER && text.words.getOrNull(denying)?.text in DENYING
    // `बकाया नहीं भरने पर` says that it is not yet paid, so the clause has to end here, or with `है`.
    return denied &&
        text.words.getOrNull(denying + 1).let { next ->
            next == null || next.sentence != text.words[denying].sentence || next.text in IS_SO ||
                ',' in text.between(denying, denying + 1)
        }
}

// A friend's `bakaya`, and `Pay before you fly!`, ask for no bill.
private fun isSaidInPassing(
    text: MessageText,
    due: Match,
    sender: SenderKind,
): Boolean {
    val word = text.words[due.first].text
    val friend = sender == SenderKind.PHONE_NUMBER && word in FRIENDS_OWE
    return friend || (word == "pay" && text.words.getOrNull(due.last + 1)?.text in YOU)
}

private fun isUpTo(
    text: MessageText,
    index: Int,
): Boolean = text.words[index].text in UNTIL && text.words.getOrNull(index - 1)?.amount != null

// `no due` owes nothing; `no.` is short for number.
private fun saysNone(
    text: MessageText,
    index: Int,
): Boolean {
    val word = text.words.getOrNull(index)?.text
    return word in NOTHING && !(word == "no" && '.' in text.between(index, index + 1))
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
