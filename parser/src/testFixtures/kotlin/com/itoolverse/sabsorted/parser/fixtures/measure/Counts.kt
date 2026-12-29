// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What is counted, and under which name.

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language

internal enum class Mistake(
    val key: String,
    val title: String,
) {
    REAL_IN_SPAM("real-in-spam", "Real messages put in Spam"),
    CODE_MISSED("code-missed", "Codes missed"),
    WRONG_CODE("wrong-code", "Wrong codes offered"),
    REAL_IN_OFFERS("real-in-offers", "Real messages put in Offers"),
    AMOUNT_WRONG("amount-wrong", "Wrong amount shown"),
    AMOUNT_MISSED("amount-missed", "Amount not read"),
    PAYEE_WRONG("payee-wrong", "Wrong payee shown"),
    PAYEE_MISSED("payee-missed", "Payee not read"),
    DATE_WRONG("date-wrong", "Wrong payment date shown"),
    DATE_MISSED("date-missed", "Payment date not read"),
    DUE_WRONG("due-wrong", "Wrong due date shown"),
    DUE_MISSED("due-missed", "Due date not read"),
    CODE_TIME_WRONG("code-time-wrong", "Wrong code lifetime read"),
    CODE_TIME_MISSED("code-time-missed", "Code lifetime not read"),
    SPAM_MISSED("spam-missed", "Spam left in the inbox"),
    WARNING_WRONG("warning-wrong", "Warnings shown wrongly"),
    WARNING_MISSED("warning-missed", "Warnings not shown"),
    BRAND_WRONG_SENDER("brand-wrong-sender", "Brand on a wrong sender"),
    BRAND_ON_PHONE("brand-on-phone", "Brand on a phone number"),
    FELL_TO_GENERAL("fell-to-general", "Fell to General"),
    SORTING_FAILED("sorting-failed", "Sorting failed"),
}

internal const val ALL = "all"
internal const val WRONG = "wrong"
internal const val MISSED = "missed"

/** Counts per language are asked of these; a message in another script is in the totals only. */
internal val LANGUAGES = listOf(Language.ENGLISH, Language.HINDI, Language.HINGLISH)

internal fun key(language: Language) = language.name.lowercase()

internal fun categoryName(
    category: ExpectedCategory,
    side: String,
) = "category-${category.name.lowercase()}-$side"

/** A message that hiding among offers would cost the person, with no alert. */
internal fun isRealNotOffer(message: LabelledSms) =
    message.category != ExpectedCategory.OFFERS && !message.expected.mayBeSpam

private val NAMES: List<String> =
    Mistake.entries.map { it.key } +
        ExpectedCategory.entries.flatMap { listOf(categoryName(it, WRONG), categoryName(it, MISSED)) }

/** The counts of one run over one set. It holds ids and numbers, never anything read from a message. */
class Measurement internal constructor(
    val set: String,
    internal val messages: List<LabelledSms>,
    internal val codesOffered: Map<String, Int>,
    private val found: Map<String, List<String>>,
) {
    /** The ids behind a count, such as `code-missed.all`; an id stands once for each mistake in it. */
    fun ids(name: String): List<String> = found[name].orEmpty()

    /** Every count of mistakes, the ones at zero included. */
    fun counts(): Map<String, Int> =
        NAMES
            .flatMap { name -> (listOf(ALL) + LANGUAGES.map(::key)).map { "$name.$it" } }
            .associateWith { ids(it).size }

    fun report(): String = reportOf(this)
}
