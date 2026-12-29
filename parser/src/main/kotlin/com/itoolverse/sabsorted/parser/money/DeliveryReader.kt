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
private val FROM_THEN = setOf("after", "from", "since")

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

// Of several days, the one that follows a delivery word most closely.
private fun nearestAfter(
    text: MessageText,
    found: List<Pair<Int, LocalDate>>,
    coming: Set<Int>,
): LocalDate? {
    val gaps =
        found.mapNotNull { (first, day) ->
            val word = coming.filter { it < first && text.words[it].sentence == text.words[first].sentence }.maxOrNull()
            word?.let { first - it to day }
        }
    val closest = gaps.minOfOrNull { it.first }
    return gaps
        .filter { it.first == closest }
        .map { it.second }
        .distinct()
        .singleOrNull()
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
    val found =
        dates
            .filter(::isArrival)
            .map { it.words.first to if (it.relative == RelativeDay.KAL) it.date.plusDays(1) else it.date }
            // Once it has arrived, a later day is for something else.
            .filter { (_, day) -> if (delivered) isPast(day, arrival) else day >= arrival }
    val date = found.map { it.second }.distinct().singleOrNull() ?: nearestAfter(text, found, coming)
    val time =
        timesIn(text)
            .filter { !delivered && isExpected(it.words.first) && wordAt(text, it.words.first - 1) !in FROM_THEN }
            .map { it.time }
            .distinct()
            .singleOrNull()
    return DeliveryDetails(date, time, delivered)
}
