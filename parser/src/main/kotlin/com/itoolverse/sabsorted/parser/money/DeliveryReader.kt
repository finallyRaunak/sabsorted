// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.DeliveryDetails
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.category.findDelivery
import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.RelativeDay
import com.itoolverse.sabsorted.parser.text.timesIn
import java.time.LocalDate

// The delivery dates of RULE-39.

private const val BEFORE_REACH = 2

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
private val ASKED_ON = setOf("booking")
private val ASKING = setOf("placed", "ordered", "booked", "dated")
private const val ASKING_REACH = 4
private val ASKED_OF = setOf("order", "booking", "parcel", "shipment", "package")

// `against booking dated`, `बुक हुआ था`: the day in such a clause is the day it was asked for.
private val BOOKED = Phrases("booked", "booking", "बुक", "book {hua}")

// `after 2 pm` is no time to expect it by.
// `13 to 15 Dec`, `13-15 Dec`: the date ends a range of days.
private val DASHES = setOf("-", "–", "—")
private val UP_TO = setOf("to", "and", "or", "&", "से", "se")
private const val LAST_DAY = 31

private val FROM_THEN = setOf("after", "from", "since")

private fun endsRange(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val before = hit.words.first - 1
    val word = wordAt(text, before) ?: return false

    fun isDay(at: Int) =
        wordAt(text, at)
            ?.removeSuffix("st")
            ?.removeSuffix("nd")
            ?.removeSuffix("rd")
            ?.removeSuffix("th")
            ?.toIntOrNull() in 1..LAST_DAY
    val dashed = isDay(before) && text.between(before, before + 1).trim() in DASHES
    return dashed || (word in UP_TO && isDay(before - 1))
}

// The day something was ordered or booked.
private fun isDayAsked(
    text: MessageText,
    hit: DateHit,
    coming: Set<Int>,
): Boolean {
    val first = hit.words.first
    val before = wordAt(text, first - 1)
    val twoBefore = wordAt(text, first - 2)
    val on = before == "on" && twoBefore in ASKED_ON
    val of = before == "of" && twoBefore in ASKED_OF
    // `order placed on Mon, 05 Dec`, unless a delivery word stands between.
    val asked =
        (first - 1 downTo first - ASKING_REACH)
            .asSequence()
            .takeWhile { it !in coming }
            .any { wordAt(text, it) in ASKING }
    return on || of || asked
}

internal fun readDelivery(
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
        return isExpected(hit.words.first) && !isDayAsked(text, hit, coming) && !onlyBooked
    }
    // Two different days, such as a range or a change of day, leave none to show.
    val arrivals = dates.filter(::isArrival)
    val date =
        arrivals
            .takeIf { hits -> hits.none { endsRange(text, it) } }
            .orEmpty()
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
