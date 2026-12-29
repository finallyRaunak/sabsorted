// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What typed text asks of the index. Nothing typed gets there but letters, marks and digits in lower case,
// so none of it is an operator, a column name or a quote. Either of two ways to find something is asked for
// with two queries, as what an `OR` inside one query binds to depends on how SQLite was built.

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

/** A typed month, with its year when one stood beside it. Each of [matches] finds messages holding it. */
internal class MonthTerm(
    val month: Int,
    val year: Int?,
    val matches: List<String>,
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

/**
 * All words of [match] must be there, one of each list in [anyOf], and each of [months]. Holds what was typed,
 * so it is never shown.
 */
internal class SearchQuery(
    val match: String,
    val anyOf: List<List<String>>,
    val months: List<MonthTerm>,
) {
    val isEmpty get() = match.isEmpty() && anyOf.isEmpty() && months.isEmpty()

    override fun toString() = "SearchQuery(content hidden)"
}

internal fun parseQuery(typed: String): SearchQuery {
    val terms = searchTerms(typed.take(MAX_TYPED)).take(MAX_WORDS)
    // The word of a term that can be found in one way only, by one word.
    val words = terms.map { it.ways.singleOrNull()?.singleOrNull() }
    val used = mutableSetOf<Int>()
    val months =
        words.indices.mapNotNull { at ->
            val word = words[at] ?: return@mapNotNull null
            val named = monthNamed(word, terms.isBesideNumber(at)) ?: return@mapNotNull null
            val beside = listOf(at + 1, at - 1)
            val yearAt = beside.firstOrNull { it !in used && words.getOrNull(it)?.matches(YEAR) == true }
            used += listOfNotNull(at, yearAt)
            monthTerm(named, word, yearAt?.let { words[it] })
        }
    val (single, several) = terms.filterIndexed { at, _ -> at !in used }.partition { it.ways.size == 1 }
    return SearchQuery(
        match = matchOf(single.flatMap { it.ways.single() }),
        anyOf = several.map { term -> term.ways.map(::matchOf) },
        months = months,
    )
}

// The typed word may be the start of a longer one. Its other spellings count only as whole words, so that
// `march` does not find `market` by way of `mar`.
private fun monthTerm(
    named: NamedMonth,
    word: String,
    year: String?,
): MonthTerm {
    val yearMatch = year?.let { " $it*" }.orEmpty()
    val spellings = listOf("$word*") + (named.spellings - word)
    return MonthTerm(named.month, year?.toInt(), spellings.map { it + yearMatch })
}

private fun matchOf(words: List<String>) = words.distinct().joinToString(" ") { "$it*" }
