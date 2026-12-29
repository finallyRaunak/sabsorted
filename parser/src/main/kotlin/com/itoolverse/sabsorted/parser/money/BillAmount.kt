// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.wordsBetween

// Which amount a bill asks for.

private const val MINIMUM_REACH = 2

// The word before the label, in `outstanding balance Rs 5` and `outstanding balance is Rs 5`.
private const val BEFORE_LABEL = 2
private const val BEFORE_LINKED_LABEL = 3

private val MINIMUM = setOf("minimum", "min", "न्यूनतम")
private val AMOUNT_NAMES = setOf("amount", "amt")

// `outstanding balance` is what is owed, not what the account holds.
private val OWING = setOf("outstanding", "due", "बकाया")

// Labels of another figure, before the amount and after it.
private val OTHER_BEFORE =
    Phrases(
        "late fee",
        "late payment fee",
        "cashback",
        "win",
        "get",
        "up to",
        "upto",
        "annual fee",
        "deposit",
        "sum assured",
        "loan amount",
        "already paid",
        "credit limit",
        "total limit",
        "लेट फीस",
        "विलंब शुल्क",
        "कैशबैक",
    )
private val OTHER_AFTER = Phrases("late fee", "cashback", "कैशबैक", "लेट फीस", "tak", "तक")
private val LABEL_LINKS = setOf("of", "is", "a", "flat", "hai", "है")

// `security deposit` names money held, where a bare `deposit` asks for payment.
private val DEPOSIT_KINDS =
    setOf("security", "caution", "refundable", "initial", "fixed", "booking", "your", "a", "the")

// `without late fee` labels the amount that is asked for.
private val LEFT_OUT = setOf("without", "excluding", "excl", "bina", "बिना")

// An amount is what an advert holds out only when one of these is tied to it: before it, with at most one
// word between, or directly after it.
private val TIED_BEFORE =
    Phrases(
        "win",
        "get",
        "unlock",
        "save",
        "offer of",
        "loan of",
        "loan up to",
        "loan upto",
        "pre-approved loan of",
        "cashback of",
    )
private val TIED_AFTER = setOf("loan", "cashback", "off", "लोन", "कैशबैक")

// Beside one of these the amount is owed, whatever else stands there.
private val OWED_BESIDE =
    setOf("due", "payable", "bill", "emi", "interest", "repayment", "instalment", "installment", "payment") +
        setOf("kist", "किस्त")

// These say what is to be paid when they stand directly before a figure.
private val TO_PAY = setOf("pay", "amount", "total", "outstanding")

// Hindi and Hinglish put these after a figure as often as before it.
private val LURES_EITHER_SIDE = Phrases("इनाम", "जीतें", "ऑफ़र", "inaam", "jeetein", "jeeto")

// In a sentence that asks for nothing, a figure after one of these is what an advert holds out.
private val LURES = Phrases("win", "pre-approved", "offer", "offers", "voucher", "prize", "prizes", "cashback")
private val ASKS =
    Phrases(
        "due",
        "dues",
        "overdue",
        "bill",
        "bills",
        "emi",
        "payable",
        "instalment",
        "installment",
        "kist",
        "देय",
        "बकाया",
        "bakaya",
        "bakaaya",
        "outstanding",
        "बिल",
        "ईएमआई",
        "किस्त",
    )
private const val LONGEST_TIE = 4
private const val LONGEST_LABEL = 3

/** The amounts that a label says are not what a bill asks for. */
internal fun neverBillAmounts(text: MessageText): Set<Int> {
    fun firstOfSentences(found: List<Match>) =
        found.groupBy { text.words[it.first].sentence }.mapValues { (_, all) -> all.minOf { it.first } }
    val asking = firstOfSentences(ASKS.all(text)).keys
    val lured = firstOfSentences(LURES.all(text)).filterKeys { it !in asking }
    val beside = firstOfSentences(LURES_EITHER_SIDE.all(text)).keys - asking
    return text.words.indices
        .filter {
            val lure = lured[text.words[it].sentence]
            val heldOut = (lure != null && lure < it) || text.words[it].sentence in beside
            text.words[it].amount != null &&
                (
                    (heldOut && !isToPay(text, it)) ||
                        isHeldOut(text, it) || isLabelledBefore(text, it) || isLabelledAfter(text, it)
                )
        }.toSet()
}

private fun isHeldOut(
    text: MessageText,
    amount: Int,
): Boolean {
    val sentence = text.words[amount].sentence

    fun word(at: Int) =
        text.words
            .getOrNull(at)
            ?.takeIf { it.sentence == sentence }
            ?.text
    val before = if (word(amount - 1) in LABEL_LINKS) amount - 2 else amount - 1
    // `Rs 4,500 loan payment` is owed: `loan` between does not part the two.
    val after = if (word(amount + 1) == "loan") amount + 2 else amount + 1
    val owed = word(before) in OWED_BESIDE || word(after) in OWED_BESIDE || isToPay(text, amount)
    val tiedBefore =
        (amount - 2..amount - 1).any { end ->
            (end downTo end - LONGEST_TIE + 1).any { start ->
                word(start) != null && word(end) != null && TIED_BEFORE.at(text, start)?.last == end &&
                    !isPartedSave(text, end, amount)
            }
        }
    return !owed && (tiedBefore || word(amount + 1) in TIED_AFTER)
}

private fun isToPay(
    text: MessageText,
    amount: Int,
): Boolean {
    val before = if (text.words.getOrNull(amount - 1)?.text in LABEL_LINKS) amount - 2 else amount - 1
    val word = text.words.getOrNull(before)
    return word != null && word.sentence == text.words[amount].sentence && word.text in TO_PAY
}

// `Please save this: Rs 799 is your bill` asks to keep a message.
private fun isPartedSave(
    text: MessageText,
    end: Int,
    amount: Int,
): Boolean =
    (end - 1..end).any { text.words.getOrNull(it)?.text == "save" } &&
        (end until amount).any { ':' in text.between(it, it + 1) }

private fun isLabelledBefore(
    text: MessageText,
    amount: Int,
): Boolean {
    var end = amount - 1
    if (text.words.getOrNull(end)?.text in LABEL_LINKS) end--
    val sentence = text.words[amount].sentence
    return (end downTo end - LONGEST_LABEL + 1).any { start ->
        val label = OTHER_BEFORE.at(text, start)?.takeIf { it.last == end && text.words[start].sentence == sentence }
        label != null && !isAskedFor(text, start)
    }
}

private fun isAskedFor(
    text: MessageText,
    label: Int,
): Boolean {
    val before = text.words.getOrNull(label - 1)?.text
    val asks = text.words[label].text == "deposit" && before !in DEPOSIT_KINDS
    return asks || before in LEFT_OUT
}

private fun isLabelledAfter(
    text: MessageText,
    amount: Int,
): Boolean {
    val next = OTHER_AFTER.at(text, amount + 1) ?: return false
    return text.words[next.first].sentence == text.words[amount].sentence && text.between(amount, amount + 1).isBlank()
}

/** The amounts that may be what a bill asks for. */
internal fun billAmounts(text: MessageText): List<Int> {
    val notOwed =
        neverBillAmounts(text) +
            limitAmounts(text) +
            balanceAmounts(text).filterNot { isOwedBalance(text, it) }
    return text.words.indices.filter { text.words[it].amount != null && it !in notOwed }
}

// The amount nearest a due word, a minimum only when there is no other.
internal fun billAmount(
    text: MessageText,
    dueWords: List<Match>,
): Pair<Int, Match>? {
    val all = billAmounts(text)
    // What is overdue is asked for now, whatever else is outstanding.
    val amounts = all.filter { isOverdue(text, it) }.ifEmpty { all }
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

// `overdue amount of Rs 5`, `overdue: Rs 5`. An overdue of nothing says nothing.
private fun isOverdue(
    text: MessageText,
    amount: Int,
): Boolean {
    var at = amount - 1
    if (text.words.getOrNull(at)?.text in LABEL_LINKS) at--
    if (text.words.getOrNull(at)?.text in AMOUNT_NAMES) at--
    val word = text.words.getOrNull(at)
    val tied = word != null && word.text == "overdue" && word.sentence == text.words[amount].sentence
    return tied && (text.words[amount].amount?.paise ?: 0) > 0
}

private fun isMinimum(
    text: MessageText,
    amount: Int,
): Boolean = (amount - MINIMUM_REACH until amount).any { text.words.getOrNull(it)?.text in MINIMUM }
