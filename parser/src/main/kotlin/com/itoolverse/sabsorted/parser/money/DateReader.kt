// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.DateDetails
import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.RelativeDay
import com.itoolverse.sabsorted.parser.text.timesIn
import com.itoolverse.sabsorted.parser.text.wordsBetween
import java.time.LocalDate

// The dates of RULE-36. A date that two readings are possible for is not stated.

private const val KAL_REACH = 8
private const val BEFORE_REACH = 2

// A year and a little: further back than this is when something was born or bought.
private const val OLDEST_DAYS = 400L

// A date with one of these before it is a deadline, a range or the day of something else.
private val NOT_MOVED_ON =
    (
        "due by before till until tak तक from to since valid upto period expires expiry expiring ends next"
    ).split(" ").toSet()
private val PAPERS = setOf("bill", "statement", "invoice", "policy", "order", "due", "expiry")
private val AS = setOf("on", "of", "at")
private val NAMES_A_DATE = setOf("date", "dated", "txn", "tareekh", "tarikh", "तारीख", "दिनांक", "dinank")
private val AFTER_ON = setOf("on", "dated")
private const val SENTENCE_END = ".!?।"
private val AFTER_THE_SENTENCE =
    (
        "avl avbl available bal balance clr total not if call sms info rs inr a/c to from at " +
            "बैलेंस शेष उपलब्ध यदि अगर"
    ).split(" ").toSet()
private val ABOUT_THE_PAYMENT = setOf("ref", "refno", "by", "via", "upi")
private val MONEY_DONE = Phrases("payment", "refund", "txn", "transaction", "रिफंड", "भुगतान")
private val STILL_TO_COME = Phrases("will", "due", "by", "{hoga}", "{jayega}")

@Suppress("LongParameterList") // What was found in the message, each by its own finder.
internal fun readDates(
    text: MessageText,
    dates: List<DateHit>,
    movement: Movement?,
    bill: Bill?,
    isDelivery: Boolean,
    arrival: LocalDate,
    today: LocalDate = arrival,
): DateDetails {
    val stated =
        when {
            // Nothing has moved yet, so no day is that of a movement.
            movement?.requested == true -> null

            movement != null -> movedOn(text, dates, movement, bill, arrival, today)
            bill == null -> paidOn(text, dates, arrival, today)
            else -> null
        }
    return DateDetails(
        transactionDate = stated ?: arrival.takeIf { movement?.requested == false },
        transactionDateStated = stated != null,
        dueDate = bill?.dueDate,
        delivery = if (isDelivery) readDelivery(text, dates, arrival) else null,
    )
}

// The date nearest the movement word, in its sentence or the amount's, or one that is named as a date.
private fun movedOn(
    text: MessageText,
    dates: List<DateHit>,
    movement: Movement,
    bill: Bill?,
    arrival: LocalDate,
    today: LocalDate,
): LocalDate? {
    val word = movement.word
    val sentences = setOf(text.words[word.first].sentence, text.words[movement.amount].sentence)
    val found =
        dates
            .filter { it.date != bill?.dueDate && !isOtherDay(text, it) }
            .filter { hit ->
                val own = text.words[hit.words.first].sentence in sentences
                own || isOnItsLine(text, hit) ||
                    (hit.words.first - BEFORE_REACH until hit.words.first).any { wordAt(text, it) in NAMES_A_DATE }
            }.mapNotNull { hit ->
                val apart = wordsBetween(Match(hit.words.first, hit.words.last), word)
                val date =
                    when (hit.relative) {
                        null, RelativeDay.TODAY -> hit.date
                        RelativeDay.KAL -> hit.date.minusDays(1).takeIf { apart <= KAL_REACH }
                        RelativeDay.TOMORROW -> null
                    }
                date?.takeIf { hasCome(it, arrival, today) }
            }
    // Two different days leave no way to tell which one it was.
    return found.distinct().singleOrNull()
}

// `On 05/12/26` or the date alone, perhaps with a time, and nothing else on the line.
private fun isOnItsLine(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val first = hit.words.first
    val afterOn = wordAt(text, first - 1) == "on" && text.startsLine(first - 1)
    return (afterOn || text.startsLine(first)) && endsLine(text, hit.words.last)
}

// Whether only a time follows the word at [last] on its line.
private fun endsLine(
    text: MessageText,
    last: Int,
): Boolean {
    val time = timesIn(text).firstOrNull { it.words.first == last + 1 || it.words.first == last + 2 }
    val joined = time != null && (time.words.first == last + 1 || wordAt(text, last + 1) == "at")
    val end = text.words[if (joined) time.words.last else last].end
    val rest =
        text.cased
            .substring(end)
            .substringBefore('\n')
            .lowercase()
            .trimStart()
    return goesNoFurther(rest.removePrefix("hrs").removePrefix("ist").trimStart())
}

// The line or the sentence ends here, or what follows is about the payment and not about the day.
private fun goesNoFurther(rest: String): Boolean {
    val first = rest.firstOrNull() ?: return true
    val clock = first == ':' && rest.getOrNull(1)?.isDigit() == true
    return when {
        first in SENTENCE_END -> mayFollow(rest.drop(1).trimStart())
        else -> first == '(' || clock || rest.takeWhile(Char::isLetter) in ABOUT_THE_PAYMENT
    }
}

// After the sentence of the date, its line may go on only about the same payment: `On 05/12/26. Not you?`
private fun mayFollow(rest: String): Boolean {
    val word = rest.takeWhile { it != ' ' && it != ':' && it != '.' }
    return rest.isEmpty() || !word.first().isLetter() || word in ABOUT_THE_PAYMENT || word in AFTER_THE_SENTENCE
}

// Without a movement, `on` a date in a sentence about a payment or a refund that is not still to come.
private fun paidOn(
    text: MessageText,
    dates: List<DateHit>,
    arrival: LocalDate,
    today: LocalDate,
): LocalDate? {
    val paid = MONEY_DONE.all(text).map { text.words[it.first].sentence }.toSet()
    val coming = STILL_TO_COME.all(text).map { text.words[it.first].sentence }.toSet()
    val asked by lazy { CodeRequests(text).sentences }
    return dates
        .filter { it.relative == null && wordAt(text, it.words.first - 1) in AFTER_ON }
        .filter { text.words[it.words.first].sentence in paid - coming }
        .filter { text.words[it.words.first].sentence !in asked }
        .filter { !isOtherDay(text, it) && hasCome(it.date, arrival, today) }
        .map { it.date }
        .distinct()
        .singleOrNull()
}

// A payment has not been made on a day after [today].
private fun hasCome(
    date: LocalDate,
    arrival: LocalDate,
    today: LocalDate,
): Boolean = date <= today && date >= arrival.minusDays(OLDEST_DAYS)

// For what has arrived, one day after arrival is allowed, for a clock in another zone.
internal fun isPast(
    date: LocalDate,
    arrival: LocalDate,
): Boolean = date <= arrival.plusDays(1) && date >= arrival.minusDays(OLDEST_DAYS)

private fun isOtherDay(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val before = wordAt(text, hit.words.first - 1)
    val twoBefore = wordAt(text, hit.words.first - 2)
    val asOn = before in AS && twoBefore == "as"
    val paper = (before in AFTER_ON || before in NAMES_A_DATE) && twoBefore in PAPERS
    val after = wordAt(text, hit.words.last + 1)
    return before in NOT_MOVED_ON || asOn || paper || after == "tak" || after == "तक"
}

internal fun wordAt(
    text: MessageText,
    index: Int,
): String? = text.words.getOrNull(index)?.text
