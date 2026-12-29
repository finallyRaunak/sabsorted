// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDetails
import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.Word

// A balance with one of these before its label is asked for, owed or counts something else.
private val NOT_HELD =
    setOf(
        "minimum",
        "min",
        "average",
        "avg",
        "required",
        "maintain",
        "keep",
        "outstanding",
        "due",
        "reward",
        "points",
        "न्यूनतम",
        "बकाया",
    )
private const val NOT_HELD_REACH = 3
private val BALANCE_WORDS = Phrases("balance", "bal", "बैलेंस", "शेष")

private val ACCOUNT_NAMES =
    setOf("card", "a/c", "account", "acct", "ac", "कार्ड") +
        setOf("खाता", "खाते", "अकाउंट", "khata", "khate", "khaata", "khaate")
private val NUMBER_LINKS = setOf("no", "number")
private val OWN = setOf("your", "aapke", "aapka", "aapki", "apke", "apka", "apki", "आपके", "आपका", "आपकी")
private const val OWN_REACH = 3

// `mobile ending 4321` names a telephone.
private val NOT_AN_ACCOUNT = setOf("mobile", "phone", "order", "sim")
private const val TELEPHONE_REACH = 3
private const val FEWEST_DIGITS = 3
private const val SHOWN_DIGITS = 4
private const val MOST_MASKED_DIGITS = 6

/** The amounts and the account of one message. The amount of a movement or a bill is the one its finder chose. */
internal fun readMoney(
    text: MessageText,
    movement: Movement?,
    bill: Bill?,
): MoneyDetails {
    fun paise(index: Int?) = index?.let { text.words[it].amount?.paise }
    val chosen =
        when {
            movement != null -> movement.amount

            bill?.amount != null -> bill.amount

            bill == null && zeroAmounts(text).isEmpty() -> firstAmount(text)

            bill == null -> otherAmount(text)

            zeroAmounts(text).isEmpty() -> otherAmount(text, neverBillAmounts(text))

            // The bill's own amount is 0: only money already received is worth showing.
            else -> receivedAmount(text)
        }
    return MoneyDetails(
        amountPaise = paise(chosen),
        direction = movement?.direction,
        payee = readPayee(text, movement, chosen),
        accountDigits = accountDigits(text, movement?.direction),
        balancePaise = paise(balance(text)),
        availableLimitPaise = paise(statedLimits(text).minOrNull() ?: cashLimits(text).minOrNull()),
    )
}

private fun firstAmount(text: MessageText): Int? = text.words.indices.firstOrNull { text.words[it].amount != null }

// When 0 is written or a bill states no amount: one that is not 0, a balance or a limit.
private fun otherAmount(
    text: MessageText,
    never: Set<Int> = emptySet(),
): Int? {
    val notIt = zeroAmounts(text) + balanceAmounts(text) + limitAmounts(text) + never
    return text.words.indices.firstOrNull { text.words[it].amount != null && it !in notIt }
}

private fun receivedAmount(text: MessageText): Int? {
    val received = (RECEIVED.all(text) + SPENT.all(text)).map { text.words[it.first].sentence }.toSet()
    val never = neverBillAmounts(text)
    return text.words.indices.firstOrNull {
        val word = text.words[it]
        word.amount != null && word.amount.paise > 0 && word.sentence in received && it !in never
    }
}

// The first labelled balance that is what the account holds.
private fun balance(text: MessageText): Int? {
    val labelled = balanceAmounts(text)
    val labels = BALANCE_WORDS.all(text).map { it.first }
    return labelled.sorted().firstOrNull { amount ->
        val label = labels.lastOrNull { it < amount } ?: amount
        !isAsked(text, label) && !isNegative(text, amount)
    }
}

// The words just before the label, up to any amount, which ends what was said before it.
private fun isAsked(
    text: MessageText,
    label: Int,
): Boolean =
    (label - 1 downTo label - NOT_HELD_REACH)
        .asSequence()
        .mapNotNull { text.words.getOrNull(it) }
        .takeWhile { it.amount == null && it.sentence == text.words[label].sentence }
        .any { it.text in NOT_HELD }

// `-Rs 500`, or an overdrawn `Rs 500 Dr`.
private fun isNegative(
    text: MessageText,
    amount: Int,
): Boolean =
    text.cased.getOrNull(text.words[amount].start - 1) == '-' ||
        text.words.getOrNull(amount + 1)?.text == "dr"

// The one account named. Of several, the reader's own; null when that cannot be told.
private fun accountDigits(
    text: MessageText,
    direction: MoneyDirection?,
): String? {
    val words = text.words
    val named = words.indices.mapNotNull { index -> digitsAt(words, index)?.let { index to it } }

    fun only(accounts: List<Pair<Int, String>>) = accounts.map { it.second }.distinct().singleOrNull()

    fun isAfter(
        index: Int,
        any: Set<String>,
    ) = (index - OWN_REACH - 1 until index).any { words.getOrNull(it)?.text in any }
    val otherSide =
        when (direction) {
            MoneyDirection.DEBIT -> setOf("to")
            MoneyDirection.CREDIT -> setOf("from")
            null -> emptySet()
        }
    return only(named)
        ?: only(named.filter { isAfter(it.first, OWN) })
        ?: only(named.filterNot { isAfter(it.first, otherSide) })
}

private fun digitsAt(
    words: List<Word>,
    index: Int,
): String? {
    val word = words[index].text
    val mask = word.takeWhile { it == 'x' || it == '*' }
    val figures = word.substring(mask.length)
    if (figures.isEmpty() || !figures.all { it in '0'..'9' }) return null
    val short = figures.length <= MOST_MASKED_DIGITS
    val before = words.getOrNull(index - 1)?.text.orEmpty()
    return when {
        mask.isNotEmpty() -> figures.takeLast(SHOWN_DIGITS).takeIf { short }
        figures.length < FEWEST_DIGITS -> null
        isNumberOfAccount(words, index, before) -> figures.takeLast(SHOWN_DIGITS)
        else -> null
    }
}

// `ending 4821`, `a/c 0032`, `card no. 4821`, `XX 4821`.
private fun isNumberOfAccount(
    words: List<Word>,
    index: Int,
    before: String,
): Boolean {
    val name = if (before in NUMBER_LINKS) words.getOrNull(index - 2)?.text else before
    val ending =
        name == "ending" &&
            (index - TELEPHONE_REACH until index).none { words.getOrNull(it)?.text in NOT_AN_ACCOUNT }
    val masked = before.length > 1 && before.all { it == 'x' }
    return ending || masked || name in ACCOUNT_NAMES
}
