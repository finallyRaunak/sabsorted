// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding, not its result.

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.RelativeDay
import com.itoolverse.sabsorted.parser.text.wordsBetween
import java.time.LocalDate

// Which date a bill is due on.

private const val DATE_REACH = 8

// `pay by` and the like are this long at most.
private const val LONGEST_DUE = 5

// `बिल बन गया है 2 दिसंबर`: the day it was made stands this close after.
private const val MADE_REACH = 2

/** A due date, the due word it stands next to and the word where it starts. */
internal class Dated(
    val date: LocalDate,
    val due: Match,
    val at: Int,
)

private const val SPAN_REACH = 3
private val DAYS = setOf("din", "days", "दिन")

// A word that says the bill was made gives the date only when no other due word has one.
internal fun dueDate(
    text: MessageText,
    dates: List<DateHit>,
    dueWords: List<Match>,
): Dated? {
    val ahead = dueWords.any { isDaysAhead(text, it) }
    val stated =
        dates.filterNot { isWhenMade(text, it) || isWhenPaid(text, it) || (ahead && it.relative == RelativeDay.TODAY) }
    val asking = dueWords.filter { MADE_WORDS.at(text, it.first) == null }
    val made = MADE_WORDS.all(text).map { it.last }.toSet()
    val others =
        stated.filterNot { hit -> (hit.words.first - MADE_REACH - 1 until hit.words.first).any { it in made } }
    return date(text, others, asking) ?: date(text, stated, dueWords)
}

// `2 din mein khatam hone wala hai. Aaj hi recharge karein`: it ends in two days, so `aaj` only urges.
private fun isDaysAhead(
    text: MessageText,
    due: Match,
): Boolean =
    (due.first - SPAN_REACH until due.first).any {
        text.words.getOrNull(it)?.text in DAYS && text.words
            .getOrNull(it - 1)
            ?.text
            ?.all(Char::isDigit) == true
    }

// `generated on 1 Dec`, `dated 01-12-26`.
private fun isWhenMade(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val before = text.words.getOrNull(hit.words.first - 1)?.text
    val twoBefore = text.words.getOrNull(hit.words.first - 2)?.text
    return before == "dated" || (before == "on" && twoBefore == "generated")
}

// The best pair of a date and a due word: in one sentence, then with no comma between, then the
// nearest, then with the date after the due word.
private fun date(
    text: MessageText,
    dates: List<DateHit>,
    dueWords: List<Match>,
): Dated? {
    val dueAt = dueWords.sortedBy { it.first }
    return dates
        .flatMap { hit -> pairs(hit, dueAt) }
        .minWithOrNull(
            compareBy<Pair<Dated, Match>>(
                { (dated, at) -> text.words[dated.due.first].sentence != text.words[at.first].sentence },
                { (dated, at) -> hasComma(text, dated.due, at) },
                { (dated, at) -> wordsBetween(at, dated.due) },
                { (dated, at) -> at.first < dated.due.first },
            ),
        )?.first
}

// The due words within reach of one date, each with the date and the words it is written in.
private fun pairs(
    hit: DateHit,
    dueAt: List<Match>,
): List<Pair<Dated, Match>> {
    val at = Match(hit.words.first, hit.words.last)
    // `कल` next to due words is the day after arrival (RULE-36).
    val day = if (hit.relative == RelativeDay.KAL) hit.date.plusDays(1) else hit.date
    val found = dueAt.binarySearchBy(at.first - DATE_REACH - LONGEST_DUE) { it.first }
    val start = if (found >= 0) found else -found - 1
    return (start until dueAt.size)
        .asSequence()
        .map { dueAt[it] }
        .takeWhile { it.first <= at.last + DATE_REACH + 1 }
        .filter { wordsBetween(at, it) <= DATE_REACH }
        .map { Dated(day, it, at.first) to at }
        .toList()
}

private fun hasComma(
    text: MessageText,
    due: Match,
    date: Match,
): Boolean {
    val (left, right) = if (due.first < date.first) due to date else date to due
    return (left.last until right.first).any { ',' in text.between(it, it + 1) }
}
