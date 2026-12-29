// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.madeUpSms
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** A labelled message before it has its full id. */
class Draft(
    val number: Int,
    val language: Language,
    val shape: String,
    val category: ExpectedCategory,
    val sender: String,
    val body: String,
    val expected: Expected,
    val arrival: LocalDate,
    val alert: BankAlert?,
    val contact: Contact,
    val wroteTo: Boolean,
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
     * [number] is the last part of the id. It stays with the message when others are added or removed.
     */
    fun message(
        number: Int,
        category: ExpectedCategory,
        body: String,
        expected: Expected = Expected(),
        from: String = sender,
        arrival: LocalDate? = null,
        alert: BankAlert? = null,
        contact: Contact = Contact.NOT_SAVED,
        wroteTo: Boolean = false,
    ) {
        val day = arrival ?: expected.transactionDate ?: USUAL_ARRIVAL
        drafts.add(Draft(number, language, shape, category, from, body, expected, day, alert, contact, wroteTo))
    }
}

fun family(
    shape: String,
    language: Language,
    sender: String,
    block: Family.() -> Unit,
): List<Draft> = Family(shape, language, sender).apply(block).drafts

/** As [numbered], for drafts that are numbered across categories: `practice-everyday-001`. */
fun everyday(
    set: String,
    drafts: List<Draft>,
): List<LabelledSms> = labelled(drafts) { "$set-$EVERYDAY-${it.number.toString().padStart(ID_DIGITS, '0')}" }

/** Gives each draft an id such as `practice-money-001`, from its category and number. */
fun numbered(
    set: String,
    drafts: List<Draft>,
): List<LabelledSms> =
    labelled(drafts) { "$set-${it.category.name.lowercase()}-${it.number.toString().padStart(ID_DIGITS, '0')}" }

private fun labelled(
    drafts: List<Draft>,
    id: (Draft) -> String,
): List<LabelledSms> =
    drafts.map { draft ->
        LabelledSms(
            id = id(draft),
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
            alert = draft.alert,
            contact = draft.contact,
            wroteTo = draft.wroteTo,
        )
    }

/** An amount in rupees, such as `"1250.50"`, as paise. */
fun paise(rupees: String): Long = BigDecimal(rupees).movePointRight(2).longValueExact()

/** A date written as `2026-11-30`. */
fun on(date: String): LocalDate = LocalDate.parse(date)

private fun noonInIndia(day: LocalDate): Long =
    day.atTime(LocalTime.NOON).toInstant(ZoneOffset.of("+05:30")).toEpochMilli()

private val USUAL_ARRIVAL = on("2026-11-10")
internal const val EVERYDAY = "everyday"
private const val ID_DIGITS = 3
