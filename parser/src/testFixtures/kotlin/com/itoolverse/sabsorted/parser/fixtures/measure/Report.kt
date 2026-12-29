// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The report a person reads. Plain words, aligned columns, counts and ids only.

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import java.io.File

private const val TITLE_WIDTH = 42
private const val CELL_WIDTH = 16
private val COLUMNS = LANGUAGES.map(::key) + ALL
private val HEADINGS = listOf("English", "Hindi", "Hinglish", "All")
private val RUN_NAMES = mapOf(KNOWN to "run A", UNKNOWN to "run B")

private val CATEGORY_WORDS =
    mapOf(
        ExpectedCategory.PEOPLE to "People",
        ExpectedCategory.MONEY to "Money",
        ExpectedCategory.ORDERS to "Orders",
        ExpectedCategory.OFFERS to "Offers",
        ExpectedCategory.OTP to "Codes (OTP)",
        ExpectedCategory.GENERAL to "General",
    )

private val WORST =
    listOf(
        Mistake.REAL_IN_SPAM,
        Mistake.REAL_MARKED,
        Mistake.CODE_MISSED,
        Mistake.QUICK_CODE_MISSED,
        Mistake.WRONG_CODE,
        Mistake.QUICK_WRONG_CODE,
        Mistake.REAL_IN_OFFERS,
        Mistake.OTHER_IN_OFFERS,
    )

private val SHOWN_FOR_BOTH =
    WORST +
        listOf(
            Mistake.PROTECTION_MISSED,
            Mistake.PROTECTION_EXTRA,
            Mistake.BRAND_WRONG_SENDER,
            Mistake.BRAND_ON_PHONE,
            Mistake.FELL_TO_GENERAL,
            Mistake.SPAM_NOT_MARKED,
            Mistake.SORTING_FAILED,
        )

// These are out of the values shown, so with none shown there is nothing that could be wrong.
private val SHOWN_VALUES =
    listOf(
        Mistake.AMOUNT_WRONG,
        Mistake.PAYEE_WRONG,
        Mistake.DATE_WRONG,
        Mistake.DUE_WRONG,
        Mistake.CODE_TIME_WRONG,
    )

private const val MADE_UP = "All messages are made up."
private const val WRITTEN_AGAINST =
    "The rules were written against these messages, so a zero here does not mean zero on real messages. " +
        "The held-back set is the fairer test."
private const val NOT_WRITTEN_AGAINST = "The rules were not written against these messages."

private val OPENING =
    """
    Run A, sender known: the set's banks are on the brand list as money senders, and contacts and
      earlier replies can be read.
    Run B, nothing known: only the brand list built into the app, and contacts and earlier replies
      unknown for every sender.
    A phone with a bank that is not on the list, or without access to contacts, behaves like run B.

    Words used
      real message: one that is not spam. For Offers: a money, order or personal message.
      General: the place for a message the rules could not put anywhere else.
      wrong: put or shown, but it should not have been.
      missed: should have been put or read, but was not.
      label: the right answer, written down beforehand.
      OTP: a one-time code.
      quick check: the fast look that decides the alert.
      unprotected: could be moved to Spam or muted by a rule.
      "1 of 20": 1 mistake where 20 could have gone wrong.
    """.trimIndent()

/** Writes the report, and the counts in the form of a baseline file beside it. */
fun Measurement.write(
    baseline: Baseline? = null,
    directory: File = File("build/reports/sorting"),
) {
    directory.mkdirs()
    File(directory, "$set.txt").writeText(report(baseline))
    File(directory, "$set-counts.txt").writeText(baselineText(this))
}

internal fun reportOf(
    measured: Measurement,
    baseline: Baseline?,
): String =
    buildString {
        val size = measured.messages.size
        appendLine("Sorting report: ${measured.set} set, ${plural(size, "message")}, rule version $RULE_VERSION")
        appendLine(MADE_UP)
        appendLine(if (measured.writtenAgainst) WRITTEN_AGAINST else NOT_WRITTEN_AGAINST)
        appendLine()
        appendLine(OPENING)
        appendLine()
        worst(measured)
        measured.runs.forEach { (run, counted) -> categories(RUN_NAMES.getValue(run), counted) }
        languages(measured, KNOWN, Mistake.entries)
        languages(measured, UNKNOWN, SHOWN_FOR_BOTH)
        appendLine("Other counts are given for run A only.")
        differences(measured)
        appendLine()
        notMeasured(measured)
        if (measured.showIds) behind(measured) else appendLine("Ids are left out of this report.")
        verdict(measured, baseline)
    }

private fun row(
    title: String,
    cells: List<String>,
) = "  " + title.padEnd(TITLE_WIDTH) + cells.joinToString("") { it.padStart(CELL_WIDTH) }

private fun nothingFor(mistake: Mistake) = if (mistake in SHOWN_VALUES) "none shown" else "none to check"

private fun outOf(
    run: Run,
    name: String,
    nothing: String = "none to check",
): String {
    val possible = run.possible(name)
    return if (possible == 0) nothing else "${run.ids(name).size} of $possible"
}

private fun StringBuilder.worst(measured: Measurement) {
    appendLine("The mistakes that matter most")
    appendLine(row("", listOf("Run A", "Run B")))
    WORST.forEach { mistake ->
        appendLine(row(mistake.title, measured.runs.map { outOf(it.second, "${mistake.key}.$ALL") }))
    }
    appendLine()
}

private fun StringBuilder.categories(
    title: String,
    run: Run,
) {
    appendLine("By category, $title")
    appendLine("  missed: of those that belong here. wrong: of those that were put here.")
    appendLine(row("", HEADINGS))
    ExpectedCategory.entries.forEach { category ->
        listOf(MISSED, WRONG).forEach { side ->
            val cells = COLUMNS.map { outOf(run, "${categoryName(category, side)}.$it") }
            appendLine(row("${CATEGORY_WORDS.getValue(category)}, $side", cells))
        }
    }
    appendLine()
}

private fun StringBuilder.languages(
    measured: Measurement,
    name: String,
    shown: List<Mistake>,
) {
    val run = measured.runs.first { it.first == name }.second
    appendLine("By language, ${RUN_NAMES.getValue(name)}")
    appendLine(row("", HEADINGS))
    val sizes =
        LANGUAGES.map { language -> measured.messages.count { it.language == language } } + measured.messages.size
    appendLine(row("Messages", sizes.map { "$it" }))
    shown.forEach { mistake ->
        appendLine(row(mistake.title, COLUMNS.map { outOf(run, "${mistake.key}.$it", nothingFor(mistake)) }))
    }
    val others = measured.messages.count { it.language !in LANGUAGES }
    appendLine("  Messages in another script, counted under All only: $others")
    appendLine()
}

// A mistake that the second run's tables leave out must still be seen.
private fun StringBuilder.differences(measured: Measurement) {
    (Mistake.entries - SHOWN_FOR_BOTH.toSet()).forEach { mistake ->
        val name = "${mistake.key}.$ALL"
        val ids = measured.unknown.ids(name)
        if (ids != measured.known.ids(name)) {
            val named = if (measured.showIds && ids.isNotEmpty()) ": ${ids.distinct().joinToString()}" else ""
            appendLine("  Run B differs, ${mistake.title}: ${outOf(measured.unknown, name, nothingFor(mistake))}$named")
        }
    }
}

private fun StringBuilder.behind(measured: Measurement) {
    val categories =
        ExpectedCategory.entries.flatMap { category ->
            listOf(MISSED, WRONG).map { "${CATEGORY_WORDS.getValue(category)}, $it" to categoryName(category, it) }
        }
    measured.runs.forEach { (run, counted) ->
        val mistakes = if (run == KNOWN) Mistake.entries else SHOWN_FOR_BOTH
        val names = mistakes.map { it.title to it.key } + categories
        appendLine("Messages behind the counts, ${RUN_NAMES.getValue(run)} (ids)")
        names.forEach { (title, name) -> listIds(title, counted.ids("$name.$ALL")) }
        appendLine()
    }
}

private fun StringBuilder.listIds(
    title: String,
    ids: List<String>,
) {
    if (ids.isEmpty()) return
    appendLine("  $title")
    ids.forEach { appendLine("    $it") }
}

private fun StringBuilder.verdict(
    measured: Measurement,
    baseline: Baseline?,
) {
    val problems = problemsAgainst(baseline, measured)
    val better = baseline?.let { betterThan(it, measured) }.orEmpty()
    if (better.isNotEmpty()) better.forEach { appendLine(it) }
    if (problems.isNotEmpty()) {
        appendLine("Problems")
        problems.forEach { appendLine("  $it") }
    }
    val zero = mustBeZero(measured).joinToString { it.title.lowercase() }
    appendLine("These must be zero in both runs: $zero.")
    appendLine(lastLine(problems.size, compared = baseline != null, countsOnly = !measured.showIds))
}

private fun lastLine(
    problems: Int,
    compared: Boolean,
    countsOnly: Boolean,
): String {
    val noEarlierRun = "NO EARLIER RUN to compare with."
    val failed = "FAILED: ${plural(problems, "problem")}, listed above."
    val passed = if (countsOnly) "PASSED (counts only)" else "PASSED"
    return when {
        problems > 0 -> if (compared) failed else "$failed $noEarlierRun"
        compared -> "$passed: nothing is worse than the last accepted run. The mistakes listed above still exist."
        else -> noEarlierRun
    }
}
