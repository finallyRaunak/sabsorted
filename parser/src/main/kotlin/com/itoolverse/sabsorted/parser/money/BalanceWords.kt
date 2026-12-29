// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.datesIn
import java.time.LocalDate

// How far a balance or limit label reaches, and which of the figures it names are not held (RULE-35).

// What may stand between a label and its figure: `balance is Rs 5`.
private val LINKS = words("is of hai है राशि rashi")

// `in your a/c XX4821`, `on card ending 4821`.
private val LEADS_TO_ACCOUNT = words("in of on for")
private val ACCOUNT_NAMES = words("a/c acct account ac card wallet खाते खाता कार्ड khata khate")
private val ACCOUNT_PARTS =
    words("your my aapke aapka apke apka आपके आपका credit debit savings bank prepaid no number ending")
private const val LONGEST_PHRASE = 8

// `as on 28 Dec`.
private val AS = words("as")
private val ON = words("on of")

private val STILL_OWED = words("due payable pending outstanding बकाया bakaya bakaaya")
private val OWING_BEFORE = words("outstanding due बकाया")
private val LOANS = words("loan लोन")
private val CARDS = words("card कार्ड")
private val HOLDING_CARDS = words("prepaid debit")
private val BILLS = words("bill बिल")
private const val BEFORE_REACH = 6
private const val CLAUSE_BREAKS = ",;|("
private val BRACKETED_SIGN = Regex("\\( ?[-‐‑‒–—―−﹣－] ?\\)")

// `Rs 500 balance hai`.
private val SAID_AFTER = words("hai है")

// Which words are a date is asked, not which day: any arrival with a leap year beside it does.
private val ANY_ARRIVAL = LocalDate.parse("2000-01-01")

private val CREDIT_LIMIT = Phrases("credit limit", "क्रेडिट लिमिट")
private val RAISED = words("increased enhanced raised revised बढ़ा badha")
private val FROM_TO = words("to from")

/** A figure that a label names, and where the label begins. */
internal class Labelled(
    val label: Int,
    val amount: Int,
)

internal fun reached(
    text: MessageText,
    labels: Phrases,
): List<Labelled> {
    val dates by lazy { datesIn(text, ANY_ARRIVAL) }
    return labels.all(text).mapNotNull { label ->
        val at = figureAfter(text, label.first, label.last + 1) { dates }
        at?.let { Labelled(label.first, it) }
    }
}

private fun figureAfter(
    text: MessageText,
    label: Int,
    from: Int,
    dates: () -> List<DateHit>,
): Int? {
    var at: Int? = from
    while (at != null && at - from <= 2 * LONGEST_PHRASE && sameClause(text, label, at)) {
        if (text.words[at].amount != null) break
        at = past(text, at, dates)
    }
    return at?.takeIf { sameClause(text, label, it) && text.words[it].amount != null }
}

// Commas and new sentences end what a label says.
private fun sameClause(
    text: MessageText,
    label: Int,
    at: Int,
): Boolean {
    val word = text.words.getOrNull(at) ?: return false
    // The brackets of `(-) 500` and `(Rs 500)` are a sign, and end nothing.
    val gap = text.between(at - 1, at).replace(BRACKETED_SIGN, "")
    val parted = gap.any { it in CLAUSE_BREAKS } && !(word.amount != null && isInBrackets(text, at))
    return word.sentence == text.words[label].sentence && !parted
}

// The word after what begins at [at], or null when it is nothing that may stand before the figure.
private fun past(
    text: MessageText,
    at: Int,
    dates: () -> List<DateHit>,
): Int? {
    fun word(index: Int) = text.words.getOrNull(index)?.text

    fun dateEnd(start: Int) = dates().firstOrNull { it.words.first == start }?.let { it.words.last + 1 }
    val here = word(at) ?: return null
    val account = pastAccount(text, if (here in LEADS_TO_ACCOUNT) at + 1 else at)
    return when {
        account != null -> account
        here in AS && word(at + 1) in ON -> dateEnd(at + 2)
        here in ON && dateEnd(at + 1) != null -> dateEnd(at + 1)
        here in LINKS -> at + 1
        else -> null
    }
}

private fun pastAccount(
    text: MessageText,
    from: Int,
): Int? {
    var at = from
    var named = false
    while (at - from < LONGEST_PHRASE && at < text.words.size) {
        val word = text.words[at]
        val number = word.amount == null && word.text.any(Char::isDigit)
        val account = word.text in ACCOUNT_NAMES || number || isAccountNumber(text.words, at)
        if (!account && word.text !in ACCOUNT_PARTS) break
        named = named || account
        at++
    }
    return at.takeIf { named }
}

/** `Rs 500 balance hai`, where the figure stands before its label. */
internal fun saidBefore(
    text: MessageText,
    labels: Phrases,
): List<Labelled> =
    labels
        .all(text)
        .filter { label ->
            val before = text.words.getOrNull(label.first - 1)
            val after = text.words.getOrNull(label.last + 1)
            before?.amount != null && before.sentence == text.words[label.first].sentence && after?.text in SAID_AFTER
        }.map { Labelled(it.first, it.first - 1) }

/** A figure that is still to be paid: `Balance Rs 5 is due`, `loan balance is Rs 5`. */
internal fun isStillOwed(
    text: MessageText,
    found: Labelled,
): Boolean {
    val words = text.words
    val sentence = words[found.amount].sentence
    val followed =
        (found.amount + 1 until words.size)
            .asSequence()
            .takeWhile { sameClause(text, found.amount, it) && words[it].amount == null }
            .any { words[it].text in STILL_OWED && words.getOrNull(it + 1)?.text != "to" }
    val lent =
        (found.label - 1 downTo maxOf(found.label - BEFORE_REACH, 0))
            .asSequence()
            .takeWhile { words[it].sentence == sentence && words[it].amount == null }
            .takeWhile { text.between(it, it + 1).none { mark -> mark in CLAUSE_BREAKS } }
            .any { words[it].text in LOANS }
    return followed || lent || isBilledCard(text, found) || words.getOrNull(found.label - 1)?.text in OWING_BEFORE
}

// `Balance on card XX4821 is Rs 5. Bill due on 5 Jan`: what a card with a bill holds is owed.
private fun isBilledCard(
    text: MessageText,
    found: Labelled,
): Boolean {
    val named = (found.label until found.amount).map { text.words[it].text }
    return named.any { it in CARDS } && named.none { it in HOLDING_CARDS } && text.words.any { it.text in BILLS }
}

/** The figures of a raised credit limit, which is neither money nor what is left to spend. */
internal fun raisedLimits(text: MessageText): Set<Int> {
    val raised =
        text.words
            .filter { it.text in RAISED }
            .map { it.sentence }
            .toSet()
    return CREDIT_LIMIT
        .all(text)
        .filter { text.words[it.first].sentence in raised }
        .flatMap { limit ->
            (limit.last + 1 until text.words.size)
                .asSequence()
                .takeWhile { text.words[it].sentence == text.words[limit.first].sentence }
                .filter { text.words[it].amount != null && text.words.getOrNull(it - 1)?.text in FROM_TO }
                .toList()
        }.toSet()
}
