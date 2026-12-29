// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The report a person reads. Plain words, aligned columns, counts and ids only.

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import java.io.File

private const val TITLE_WIDTH = 32
private const val CELL_WIDTH = 10
private val COLUMNS = LANGUAGES.map(::key) + ALL
private val HEADINGS = listOf("English", "Hindi", "Hinglish", "All")

private val CATEGORY_WORDS =
    mapOf(
        ExpectedCategory.PEOPLE to "People",
        ExpectedCategory.MONEY to "Money",
        ExpectedCategory.ORDERS to "Orders",
        ExpectedCategory.OFFERS to "Offers",
        ExpectedCategory.OTP to "Codes (OTP)",
        ExpectedCategory.GENERAL to "General",
    )

private val WORST = Mistake.entries.take(4)

/** Writes the report, and the counts in the form of a baseline file beside it. */
fun Measurement.write(directory: File = File("build/reports/sorting")) {
    directory.mkdirs()
    File(directory, "$set.txt").writeText(report())
    File(directory, "$set-counts.txt").writeText(baselineText(counts()))
}

internal fun reportOf(measured: Measurement): String =
    buildString {
        val size = measured.messages.size
        appendLine("Sorting report: ${measured.set} set, $size messages, rule version $RULE_VERSION")
        appendLine()
        appendLine("The four mistakes that matter most")
        WORST.forEach { appendLine(row(it.title, listOf(outOf(measured, it, ALL)))) }
        appendLine()
        categories(measured)
        languages(measured)
        notMeasured(measured)
        behind(measured)
    }

private fun row(
    title: String,
    cells: List<String>,
) = "  " + title.padEnd(TITLE_WIDTH) + cells.joinToString("") { it.padStart(CELL_WIDTH) }

private fun inLanguage(
    message: LabelledSms,
    column: String,
) = column == ALL || key(message.language) == column

/** How many could have gone wrong, for the four counts that are stated as "n of m". */
private fun outOf(
    measured: Measurement,
    mistake: Mistake,
    column: String,
): String {
    val messages = measured.messages.filter { inLanguage(it, column) }
    val possible =
        when (mistake) {
            Mistake.REAL_IN_SPAM -> messages.count { !it.expected.mayBeSpam }
            Mistake.CODE_MISSED -> messages.sumOf { it.expected.codes.size }
            Mistake.WRONG_CODE -> measured.codesOffered.getValue(column)
            Mistake.REAL_IN_OFFERS -> messages.count(::isRealNotOffer)
            else -> null
        }
    val count = measured.ids("${mistake.key}.$column").size
    return if (possible == null) "$count" else "$count of $possible"
}

private fun StringBuilder.categories(measured: Measurement) {
    appendLine("By category")
    appendLine("  wrong = put here but belongs elsewhere; missed = belongs here but was put elsewhere")
    appendLine(row("", HEADINGS.flatMap { listOf(it, "") }).trimEnd())
    appendLine(row("", COLUMNS.flatMap { listOf(WRONG, MISSED) }))
    ExpectedCategory.entries.forEach { category ->
        val cells =
            COLUMNS.flatMap { column ->
                listOf(WRONG, MISSED).map { "${measured.ids("${categoryName(category, it)}.$column").size}" }
            }
        appendLine(row(CATEGORY_WORDS.getValue(category), cells))
    }
    appendLine()
}

private fun StringBuilder.languages(measured: Measurement) {
    appendLine("By language")
    appendLine(row("", HEADINGS))
    appendLine(row("Messages", COLUMNS.map { column -> "${measured.messages.count { inLanguage(it, column) }}" }))
    Mistake.entries.forEach { mistake ->
        appendLine(row(mistake.title, COLUMNS.map { outOf(measured, mistake, it) }))
    }
    val others = measured.messages.count { it.language !in LANGUAGES }
    appendLine("  Messages in another script, counted under All only: $others")
    appendLine()
}

private fun StringBuilder.notMeasured(measured: Measurement) {
    val expected = measured.messages.map { it.expected }
    val timed = expected.count { it.validMinutes != null }
    val coded = expected.count { it.codes.isNotEmpty() }
    val unnamed = expected.count { it.suspicious && it.warnings.isEmpty() }
    appendLine("What this report does not measure")
    appendLine("  Not labelled in any set: money in or out, account digits, balance, card limit, delivery date")
    appendLine("  and time, the words shown with a code, the brand's name, tags and the reason shown.")
    appendLine("  Code protection is labelled but is checked by other tests, not counted here.")
    appendLine("  Code lifetime is counted only where labelled: $timed of $coded messages with a code.")
    appendLine("  Messages that expect a warning of no labelled kind (only its presence is counted): $unnamed")
    appendLine()
}

private fun StringBuilder.behind(measured: Measurement) {
    appendLine("Messages behind the counts (ids)")
    val names =
        Mistake.entries.map { it.title to it.key } +
            ExpectedCategory.entries.flatMap { category ->
                listOf(WRONG, MISSED).map {
                    "${CATEGORY_WORDS.getValue(category)}, $it" to categoryName(category, it)
                }
            }
    names.forEach { (title, name) ->
        val ids = measured.ids("$name.$ALL")
        if (ids.isNotEmpty()) {
            appendLine("  $title")
            ids.forEach { appendLine("    $it") }
        }
    }
}
