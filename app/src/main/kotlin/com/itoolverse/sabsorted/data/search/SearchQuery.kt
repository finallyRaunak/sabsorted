// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What typed text asks of the index. Nothing typed gets there but letters, marks and digits in lower case,
// each with a `*`, so none of it is an operator, a column name or a quote.

package com.itoolverse.sabsorted.data.search

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

private const val MAX_TYPED = 500
private const val MAX_WORDS = 16
private val YEAR = Regex("""(?:19|20)\d\d""")

// A message dated outside these is found by its words alone.
private const val FIRST_YEAR = 1970
private const val LAST_YEAR = 2100
private val YEARS = FIRST_YEAR..LAST_YEAR

/** A typed month, with its year when one stood beside it. [match] finds the messages that hold the words. */
internal class MonthTerm(
    val month: Int,
    val year: Int?,
    val match: String,
) {
    /** The times that are in this month, in [zone]: of one year, or of each from [oldestMs] to [newestMs]. */
    fun ranges(
        zone: ZoneId,
        oldestMs: Long,
        newestMs: Long,
    ): List<LongRange> {
        fun yearOf(ms: Long) =
            Instant
                .ofEpochMilli(ms)
                .atZone(zone)
                .year
                .coerceIn(YEARS)
        val years = if (year != null) year..year else yearOf(oldestMs)..yearOf(newestMs)
        return years.map { timesOf(YearMonth.of(it, month), zone) }
    }
}

internal fun timesOf(
    month: YearMonth,
    zone: ZoneId,
): LongRange {
    fun start(of: YearMonth) =
        of
            .atDay(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
    return start(month) until start(month.plusMonths(1))
}

/** All words of [match] must be there, and each of [months]. Holds what was typed, so it is never shown. */
internal class SearchQuery(
    val match: String,
    val months: List<MonthTerm>,
) {
    val isEmpty get() = match.isEmpty() && months.isEmpty()

    override fun toString() = "SearchQuery(content hidden)"
}

internal fun parseQuery(typed: String): SearchQuery {
    val words = searchWords(typed.take(MAX_TYPED)).take(MAX_WORDS)
    val used = mutableSetOf<Int>()
    val months =
        words.indices.mapNotNull { at ->
            val month = monthNamed(words[at]) ?: return@mapNotNull null
            val beside = listOf(at + 1, at - 1)
            val yearAt = beside.firstOrNull { it !in used && words.getOrNull(it)?.matches(YEAR) == true }
            used += listOfNotNull(at, yearAt)
            val year = yearAt?.let { words[it] }
            MonthTerm(month, year?.toInt(), matchOf(listOfNotNull(words[at], year)))
        }
    return SearchQuery(matchOf(words.filterIndexed { at, _ -> at !in used }), months)
}

private fun matchOf(words: List<String>) = words.distinct().joinToString(" ") { "$it*" }
