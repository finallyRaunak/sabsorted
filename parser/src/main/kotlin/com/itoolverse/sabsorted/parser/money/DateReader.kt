// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.DateDetails
import com.itoolverse.sabsorted.parser.DeliveryDetails
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.category.findDelivery
import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.RelativeDay
import com.itoolverse.sabsorted.parser.text.timesIn
import com.itoolverse.sabsorted.parser.text.wordsBetween
import java.time.LocalDate

// The dates of RULE-36 and RULE-39. A date that two readings are possible for is not stated.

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
private val NAMES_A_DATE = setOf("date", "dated", "txn", "tareekh", "तारीख")
private val AFTER_ON = setOf("on", "dated")
private val AFTER_A_TIME = setOf("", "hrs", "ist")
private val MONEY_DONE = Phrases("payment", "refund", "txn", "transaction", "रिफंड", "भुगतान")
private val STILL_TO_COME = Phrases("will", "due", "by", "{hoga}", "{jayega}")

private val DELIVERY_TALK =
    Phrases(
        "delivery",
        "delivered",
        "deliver~",
        "arriving",
        "arrive",
        "arrives",
        "expected",
        "reach",
        "डिलीवरी",
        "डिलीवर",
        "पहुंच~",
        "आएगा",
        "आएगी",
        "आएंगे",
        "pahunch~",
        "aayega",
        "aayegi",
        "aayenge",
    )
private val SENT_OFF = setOf("shipped", "dispatched")

// `placed on`, `booking of`: the word two before the date and the one directly before it.
private val ASKED_ON = setOf("placed", "ordered", "booked", "booking")
private val ASKED_OF = setOf("order", "booking", "parcel", "shipment", "package")

// `against booking dated`, `बुक हुआ था`: the day in such a clause is the day it was asked for.
private val BOOKED = Phrases("booked", "booking", "बुक", "book {hua}")

// `after 2 pm` is no time to expect it by.
private val FROM_THEN = setOf("after", "from", "since")

@Suppress("LongParameterList") // What was found in the message, each by its own finder.
internal fun readDates(
    text: MessageText,
    dates: List<DateHit>,
    movement: Movement?,
    bill: Bill?,
    isDelivery: Boolean,
    arrival: LocalDate,
): DateDetails {
    val stated =
        when {
            movement != null -> movedOn(text, dates, movement, bill, arrival)
            bill == null -> paidOn(text, dates, arrival)
            else -> null
        }
    return DateDetails(
        transactionDate = stated ?: arrival.takeIf { movement != null },
        transactionDateStated = stated != null,
        dueDate = bill?.dueDate,
        delivery = if (isDelivery) delivery(text, dates, arrival) else null,
    )
}

// The date nearest the movement word, in its sentence or the amount's, or one that is named as a date.
private fun movedOn(
    text: MessageText,
    dates: List<DateHit>,
    movement: Movement,
    bill: Bill?,
    arrival: LocalDate,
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
                date?.takeIf { isPast(it, arrival) }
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
    val rest = text.cased.substring(end).substringBefore('\n')
    return rest.trim(' ', '.').lowercase() in AFTER_A_TIME
}

// Without a movement, `on` a date in a sentence about a payment or a refund that is not still to come.
private fun paidOn(
    text: MessageText,
    dates: List<DateHit>,
    arrival: LocalDate,
): LocalDate? {
    val paid = MONEY_DONE.all(text).map { text.words[it.first].sentence }.toSet()
    val coming = STILL_TO_COME.all(text).map { text.words[it.first].sentence }.toSet()
    return dates
        .filter { it.relative == null && wordAt(text, it.words.first - 1) in AFTER_ON }
        .filter { text.words[it.words.first].sentence in paid - coming }
        .filter { !isOtherDay(text, it) && isPast(it.date, arrival) }
        .map { it.date }
        .distinct()
        .singleOrNull()
}

// A day after arrival has not happened; one day is allowed for a clock in another zone.
private fun isPast(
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

private fun wordAt(
    text: MessageText,
    index: Int,
): String? = text.words.getOrNull(index)?.text

// The day something was ordered or booked.
private fun isDayAsked(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val before = wordAt(text, hit.words.first - 1)
    val twoBefore = wordAt(text, hit.words.first - 2)
    val on = before == "on" && twoBefore in ASKED_ON
    val of = before == "of" && twoBefore in ASKED_OF
    return before == "dated" || on || of
}

private fun delivery(
    text: MessageText,
    dates: List<DateHit>,
    arrival: LocalDate,
): DeliveryDetails {
    val delivered = findDelivery(text, SenderKind.BUSINESS_HEADER)?.delivered == true
    val spoken = DELIVERY_TALK.all(text).map { text.words[it.first].sentence }.toSet()

    val booked = BOOKED.all(text).map { it.first }.toSet()

    fun isExpected(first: Int) =
        text.words[first].sentence in spoken &&
            (first - BEFORE_REACH - 1 until first).none { wordAt(text, it) in SENT_OFF }

    val coming = DELIVERY_TALK.all(text).map { it.first }.toSet()

    fun isArrival(hit: DateHit): Boolean {
        val clause = text.clause(hit.words.first, hit.words.last)
        val onlyBooked = clause.any { it in booked } && clause.none { it in coming }
        return isExpected(hit.words.first) && !isDayAsked(text, hit) && !onlyBooked
    }
    val date =
        dates
            .filter(::isArrival)
            .map { if (it.relative == RelativeDay.KAL) it.date.plusDays(1) else it.date }
            // Once it has arrived, a later day is for something else.
            .filter { if (delivered) isPast(it, arrival) else it >= arrival }
            .distinct()
            .singleOrNull()
    val time =
        timesIn(text)
            .filter { !delivered && isExpected(it.words.first) && wordAt(text, it.words.first - 1) !in FROM_THEN }
            .map { it.time }
            .distinct()
            .singleOrNull()
    return DeliveryDetails(date, time, delivered)
}
