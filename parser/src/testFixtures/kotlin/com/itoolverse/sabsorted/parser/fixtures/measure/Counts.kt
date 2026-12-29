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
    REAL_MARKED("real-marked", "Real messages marked as possible scam"),
    CODE_MISSED("code-missed", "Codes missed"),
    QUICK_CODE_MISSED("quick-code-missed", "Codes missed by the quick check"),
    WRONG_CODE("wrong-code", "Wrong codes offered"),
    QUICK_WRONG_CODE("quick-wrong-code", "Wrong codes from the quick check"),
    REAL_IN_OFFERS("real-in-offers", "Real messages put in Offers"),
    OTHER_IN_OFFERS("other-in-offers", "Codes and General messages put in Offers"),
    PROTECTION_MISSED("protection-missed", "Code messages left unprotected"),
    PROTECTION_EXTRA("protection-extra", "Protected with no code expected"),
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
    SPAM_NOT_MARKED("spam-not-marked", "Spam not marked"),
    WARNING_WRONG("warning-wrong", "Warnings where none is expected"),
    WARNING_OTHER_KIND("warning-kind", "Warnings of a kind not expected"),
    WARNING_MISSED("warning-missed", "Expected warnings not shown"),
    BRAND_WRONG_SENDER("brand-wrong-sender", "Brand on a wrong sender"),
    BRAND_ON_PHONE("brand-on-phone", "Brand on a phone number"),
    FELL_TO_GENERAL("fell-to-general", "Fell to General"),
    SORTING_FAILED("sorting-failed", "Sorting failed"),
}

internal const val PRACTICE = "practice"

internal fun plural(
    count: Int,
    word: String,
) = if (count == 1) "$count $word" else "$count ${word}s"

internal const val ALL = "all"
internal const val WRONG = "wrong"
internal const val MISSED = "missed"

/** The two runs, by the word their counts start with. */
internal const val KNOWN = "known"
internal const val UNKNOWN = "unknown"

/** Counts per language are asked of these; a message in another script is in the totals only. */
internal val LANGUAGES = listOf(Language.ENGLISH, Language.HINDI, Language.HINGLISH)

internal fun key(language: Language) = language.name.lowercase()

internal fun categoryName(
    category: ExpectedCategory,
    side: String,
) = "category-${category.name.lowercase()}-$side"

/** The messages that RULE-57 names for Offers, and the others that must not be hidden there. */
internal val IN_RULE_57 = setOf(ExpectedCategory.MONEY, ExpectedCategory.ORDERS, ExpectedCategory.PEOPLE)
internal val OTHERS = setOf(ExpectedCategory.OTP, ExpectedCategory.GENERAL)

internal fun isReal(
    message: LabelledSms,
    categories: Set<ExpectedCategory>,
) = message.category in categories && !message.expected.mayBeSpam

private val NAMES: List<String> =
    Mistake.entries.map { it.key } +
        ExpectedCategory.entries.flatMap { listOf(categoryName(it, WRONG), categoryName(it, MISSED)) }

/** The counts of one run. Names are such as `code-missed.all` or `code-missed.hindi`. */
class Run internal constructor(
    private val found: Map<String, List<String>>,
    private val chances: Map<String, Int>,
) {
    /** The ids behind a count; an id stands once for each mistake in it. */
    fun ids(name: String): List<String> = found[name].orEmpty()

    /** How many could have gone wrong. */
    fun possible(name: String): Int = chances[name] ?: 0

    /** Every count of mistakes, the ones at zero included. */
    fun counts(): Map<String, Int> =
        NAMES
            .flatMap { name -> (listOf(ALL) + LANGUAGES.map(::key)).map { "$name.$it" } }
            .associateWith { ids(it).size }
}

/** The two runs over one set. It holds ids and numbers, never anything read from a message. */
class Measurement internal constructor(
    val set: String,
    internal val messages: List<LabelledSms>,
    val known: Run,
    val unknown: Run,
    val showIds: Boolean,
    internal val writtenAgainst: Boolean,
) {
    internal val runs = listOf(KNOWN to known, UNKNOWN to unknown)

    /** The counts of both runs, such as `unknown.code-missed.all`. */
    fun counts(): Map<String, Int> =
        runs
            .flatMap { (run, counted) -> counted.counts().map { "$run.${it.key}" to it.value } }
            .toMap()

    /** With no [baseline], only what is never allowed is checked. */
    fun report(baseline: Baseline? = null): String = reportOf(this, baseline)
}
