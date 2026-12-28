// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.madeUpSms
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** A labelled message before it has its id. */
@Suppress("LongParameterList") // The parts of a LabelledSms, before numbering.
class Draft(
    val language: Language,
    val shape: String,
    val category: ExpectedCategory,
    val sender: String,
    val body: String,
    val expected: Expected,
    val arrival: LocalDate,
)

/** Messages that share one wording family, language and usual sender. */
class Family(
    private val shape: String,
    private val language: Language,
    private val sender: String,
) {
    val drafts = mutableListOf<Draft>()

    /**
     * Adds a message. It arrives at noon in India on [arrival], which is by default the
     * transaction date, or 10 November 2026 when there is none.
     */
    fun message(
        category: ExpectedCategory,
        body: String,
        expected: Expected = Expected(),
        from: String = sender,
        arrival: LocalDate? = null,
    ) {
        val day = arrival ?: expected.transactionDate ?: USUAL_ARRIVAL
        drafts.add(Draft(language, shape, category, from, body, expected, day))
    }
}

fun family(
    shape: String,
    language: Language,
    sender: String,
    block: Family.() -> Unit,
): List<Draft> = Family(shape, language, sender).apply(block).drafts

/** Gives each draft an id such as `practice-money-001`, counted within its category. */
fun numbered(
    set: String,
    drafts: List<Draft>,
): List<LabelledSms> {
    val counts = mutableMapOf<ExpectedCategory, Int>()
    return drafts.map { draft ->
        val number = counts.merge(draft.category, 1, Int::plus)
        LabelledSms(
            id = "$set-${draft.category.name.lowercase()}-${number.toString().padStart(ID_DIGITS, '0')}",
            sms =
                madeUpSms {
                    sender = draft.sender
                    body = draft.body
                    receivedAtMillis = noonInIndia(draft.arrival)
                },
            language = draft.language,
            shape = draft.shape,
            category = draft.category,
            expected = draft.expected,
        )
    }
}

/** An amount in rupees, such as `"1250.50"`, as paise. */
fun paise(rupees: String): Long = BigDecimal(rupees).movePointRight(2).longValueExact()

/** A date written as `2026-11-30`. */
fun on(date: String): LocalDate = LocalDate.parse(date)

private fun noonInIndia(day: LocalDate): Long =
    day.atTime(LocalTime.NOON).toInstant(ZoneOffset.of("+05:30")).toEpochMilli()

private val USUAL_ARRIVAL = on("2026-11-10")
private const val ID_DIGITS = 3
