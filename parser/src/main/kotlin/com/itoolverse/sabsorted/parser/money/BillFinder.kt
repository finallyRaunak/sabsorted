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
import com.itoolverse.sabsorted.parser.text.Phrases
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
private const val MINIMUM_REACH = 2

// The word before the label, in `outstanding balance Rs 5` and `outstanding balance is Rs 5`.
private const val BEFORE_LABEL = 2
private const val BEFORE_LINKED_LABEL = 3

private val DUE_WORDS =
    Phrases(
        "due",
        "overdue",
        "outstanding",
        "last date",
        "pay by",
        "bill generated",
        "bill is ready",
        "bill ban {gaya}",
        "बिल बन {gaya}",
        "expires",
        "expiring",
        "ends soon",
        "recharge before",
        "will be debited",
        "auto-debit",
        "autopay",
        "डेबिट {hoga}",
        "debit {hoga}",
        "debit ho {jayega}",
        "कटेगा",
        "कटेगी",
        "कटेंगे",
        "katega",
        "katenge",
        "कट {jayega}",
        "kat {jayega}",
        "देय",
        "बकाया",
        "अंतिम तारीख",
        "आखिरी तारीख",
        "aakhri tareekh",
        "aakhri tarikh",
        "akhri tarikh",
        "समाप्त होने",
        "समाप्त {hoga}",
        "समाप्त हो {jayega}",
        "खत्म {hoga}",
        "खत्म हो",
        "खत्म होने",
        "khatam {hoga}",
        "khatam ho",
        "khatam hone",
        "due hai",
        "bhar {dein}",
        "भर {dein}",
    )
private val EXPIRY_WORDS = Phrases("expires", "expiring", "ends soon")
private val OFFER_WORDS = Phrases("offer", "sale", "discount", "ऑफ़र")

// A person says their own pack is over; nothing is asked of the reader.
private val ALREADY_OVER = Phrases("khatam ho {gaya}", "खत्म हो {gaya}")
private val AT_THE_DOOR = Phrases("cash on delivery", "cod", "pay on delivery")

// In this order when two bill words are as near.
private val BILL_WORDS =
    listOf(
        BillKind.INSTALMENT to Phrases("emi", "instalment", "installment", "kist", "किस्त"),
        BillKind.CARD to Phrases("card"),
        BillKind.RECHARGE to Phrases("recharge", "plan", "रिचार्ज"),
        BillKind.FEE to Phrases("fee", "fees", "फ़ीस"),
        BillKind.BILL to Phrases("bill", "बिल"),
        BillKind.OTHER to Phrases("premium", "loan", "subscription", "mandate", "rent", "tax", "प्रीमियम"),
    )
private val HINDI_CARD = Phrases("कार्ड")
private val OWED = Phrases("बकाया", "देय")
private val MINIMUM = setOf("minimum", "min", "न्यूनतम")

// `outstanding balance` is what is owed, not what the account holds.
private val OWING = setOf("outstanding", "due", "बकाया")

private class BillWord(
    val kind: BillKind,
    val word: Match,
)

internal fun findBill(
    text: MessageText,
    sender: SenderKind,
    dates: List<DateHit>,
): Bill? {
    val billWords = if (AT_THE_DOOR.isIn(text)) emptyList() else billWords(text)
    val dueWords = if (billWords.isEmpty()) emptyList() else dueWords(text, sender)
    val hasValue = dates.isNotEmpty() || text.words.any { it.amount != null }
    if (dueWords.isEmpty() || !hasValue) return null
    val amount = amount(text, dueWords)
    val date = date(dates, dueWords)
    val dueWord = amount?.second ?: date?.second ?: dueWords.first()
    val billWord = billWords.minBy { wordsBetween(it.word, dueWord) }
    return Bill(kindOf(text, billWord), billWord.word, dueWord, amount?.first, date?.first)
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
        (dueTo && text.words[due.first].text == "due") || offerEnds || due.first in over
    }
}

// The amount nearest a due word, a minimum only when there is no other.
private fun amount(
    text: MessageText,
    dueWords: List<Match>,
): Pair<Int, Match>? {
    val notOwed =
        limitAmounts(text) +
            balanceAmounts(text).filterNot { isOwedBalance(text, it) }
    val amounts = text.words.indices.filter { text.words[it].amount != null && it !in notOwed }
    val whole = amounts.filterNot { isMinimum(text, it) }.ifEmpty { amounts }
    val dueAt = dueWords.sortedBy { it.first }
    return whole
        .map { index -> index to nearest(dueAt, index) }
        .minByOrNull { (index, due) -> wordsBetween(Match(index, index), due) }
}

private fun isOwedBalance(
    text: MessageText,
    amount: Int,
): Boolean =
    listOf(amount - BEFORE_LABEL, amount - BEFORE_LINKED_LABEL).any {
        val word = text.words.getOrNull(it)
        word != null && word.sentence == text.words[amount].sentence && word.text in OWING
    }

private fun isMinimum(
    text: MessageText,
    amount: Int,
): Boolean = (amount - MINIMUM_REACH until amount).any { text.words.getOrNull(it)?.text in MINIMUM }

// [sorted] is in text order and not empty, so only the neighbours of [index] need a look.
private fun nearest(
    sorted: List<Match>,
    index: Int,
): Match {
    val found = sorted.binarySearchBy(index) { it.first }
    val after = if (found >= 0) found else -found - 1
    val around = listOfNotNull(sorted.getOrNull(after - 1), sorted.getOrNull(after))
    return around.minBy { wordsBetween(Match(index, index), it) }
}

private fun date(
    dates: List<DateHit>,
    dueWords: List<Match>,
): Pair<LocalDate, Match>? {
    val dueAt = dueWords.sortedBy { it.first }
    return dates
        .map { hit ->
            val at = Match(hit.words.first, hit.words.last)
            val due = nearest(dueAt, at.first)
            // `कल` next to due words is the day after arrival (RULE-36).
            val day = if (hit.relative == RelativeDay.KAL) hit.date.plusDays(1) else hit.date
            Triple(day, due, wordsBetween(at, due))
        }.filter { it.third <= DATE_REACH }
        .minByOrNull { it.third }
        ?.let { it.first to it.second }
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
