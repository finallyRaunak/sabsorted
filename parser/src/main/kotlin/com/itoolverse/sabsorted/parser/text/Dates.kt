// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import java.time.LocalDate
import java.time.Month
import java.time.Year
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** `KAL` is `कल` or `kal`, which may mean the day before or after: the words around it decide (RULE-36). */
internal enum class RelativeDay { TODAY, TOMORROW, KAL }

/** A date in the text. For [RelativeDay.KAL], [date] is the day of arrival. */
internal class DateHit(
    val words: IntRange,
    val date: LocalDate,
    val relative: RelativeDay?,
)

/** A date as written; [year] is null when none is stated. */
internal class WrittenDate(
    val words: IntRange,
    val day: Int,
    val month: Int,
    val year: Int?,
)

private val RELATIVE =
    mapOf(
        "today" to RelativeDay.TODAY,
        "aaj" to RelativeDay.TODAY,
        "आज" to RelativeDay.TODAY,
        "tomorrow" to RelativeDay.TOMORROW,
        "kal" to RelativeDay.KAL,
        "कल" to RelativeDay.KAL,
    )

private val ENGLISH_MONTHS =
    "january february march april may june july august september october november december".split(" ")

// The spellings of each month, January first.
private val HINDI_MONTHS =
    listOf(
        "जनवरी",
        "फरवरी",
        "मार्च",
        "अप्रैल",
        "मई",
        "जून",
        "जुलाई",
        "अगस्त",
        "सितंबर सितम्बर",
        "अक्टूबर अक्तूबर",
        "नवंबर नवम्बर",
        "दिसंबर दिसम्बर",
    )

private const val SHORT_NAME = 3

private val MONTHS: Map<String, Int> =
    buildMap {
        ENGLISH_MONTHS.forEachIndexed { index, name ->
            put(name, index + 1)
            put(name.take(SHORT_NAME), index + 1)
        }
        put("sept", ENGLISH_MONTHS.indexOf("september") + 1)
        HINDI_MONTHS.forEachIndexed { index, names ->
            for (name in names.split(" ")) put(TextFolding.fold(name), index + 1)
        }
    }

private val ORDINALS = listOf("st", "nd", "rd", "th")
private val DAY_MONTH_GAPS = setOf("", " ", "-", "/")
private val YEAR_GAPS = setOf("-", "/", "'")

// After a space or a comma, only four figures are a year.
private val LONG_YEAR_GAPS = setOf(" ", ", ")

// Two month names are also verbs: these are the words that show it.
private val SUBJECTS_BEFORE_MAY = "you we i it they he she this that".split(" ").toSet()
private val WORDS_AFTER_MAY = "be have not also apply take".split(" ").toSet()
private val WORDS_AFTER_MAR = "ja jao gaya gayi gaye do diya raha rahe".split(" ").toSet()
private const val LONG_YEAR = 4
private const val GLUED_ORDINAL = 2

private object VerbMonths {
    // `you may`, `may be`, `mar jao`: only the word directly beside it, with a space between, says so.
    fun isVerb(
        text: MessageText,
        at: Int,
    ): Boolean =
        when (text.words[at].text) {
            "may" -> beside(text, at - 1, at - 1) in SUBJECTS_BEFORE_MAY || beside(text, at, at + 1) in WORDS_AFTER_MAY
            "mar" -> beside(text, at, at + 1) in WORDS_AFTER_MAR
            else -> false
        }

    // The word at [other], when it and the next one from [left] are apart by a space only.
    private fun beside(
        text: MessageText,
        left: Int,
        other: Int,
    ): String? {
        val joined = left >= 0 && left + 1 < text.words.size && text.between(left, left + 1) == " "
        return if (joined) text.words[other].text else null
    }
}

/** The dates of a message, in the order of the text. */
internal fun datesIn(
    text: MessageText,
    arrival: LocalDate,
): List<DateHit> {
    val found = ArrayList<DateHit>()
    var index = 0
    while (index < text.words.size) {
        val hit = relativeDate(text, index, arrival) ?: writtenDate(text, index)?.let { dated(it, arrival) }
        if (hit != null) found.add(hit)
        index = hit?.let { it.words.last + 1 } ?: (index + 1)
    }
    return found
}

private fun relativeDate(
    text: MessageText,
    index: Int,
    arrival: LocalDate,
): DateHit? {
    val relative = RELATIVE[text.words[index].text] ?: return null
    val date = if (relative == RelativeDay.TOMORROW) arrival.plusDays(1) else arrival
    return DateHit(index..index, date, relative)
}

// Null for a day that the year, or every year near arrival, does not have.
private fun dated(
    written: WrittenDate,
    arrival: LocalDate,
): DateHit? {
    val years = written.year?.let(::listOf) ?: (arrival.year - 1..arrival.year + 1).toList()
    val date =
        years
            .filter { written.day in 1..Month.of(written.month).length(Year.isLeap(it.toLong())) }
            .map { LocalDate.of(it, written.month, written.day) }
            .minByOrNull { abs(ChronoUnit.DAYS.between(arrival, it)) }
    return date?.let { DateHit(written.words, it, null) }
}

private fun writtenDate(
    text: MessageText,
    index: Int,
): WrittenDate? =
    numericDate(text, index)
        ?: gluedDate(text, index)
        ?: dayThenMonth(text, index)
        ?: monthThenDay(text, index)

// `27DEC26` and `27Dec`.
private fun gluedDate(
    text: MessageText,
    index: Int,
): WrittenDate? {
    val word = text.words[index].text
    val figures = word.takeWhile { it in '0'..'9' }
    val rest = word.substring(figures.length)
    val name = rest.takeWhile { it !in '0'..'9' }
    val tail = rest.substring(name.length)
    val day = dayOf(figures)
    val month = MONTHS[name]
    val year = yearOf(tail)
    val valid = day != null && month != null && (tail.isEmpty() || year != null)
    return if (valid) WrittenDate(index..index, day!!, month!!, year) else null
}

// `27 Dec 2026`, `27-Dec-26`, `2 जनवरी`.
private fun dayThenMonth(
    text: MessageText,
    index: Int,
): WrittenDate? {
    val day = dayIn(text.words[index])
    val month = text.words.getOrNull(index + 1)?.let { MONTHS[it.text] }
    if (day == null || month == null || text.between(index, index + 1) !in DAY_MONTH_GAPS) return null
    val date = WrittenDate(index..index + 1, day, month, null)
    return if (VerbMonths.isVerb(text, index + 1)) null else withYear(text, date)
}

// `Dec 27`, `December 27, 2026`.
private fun monthThenDay(
    text: MessageText,
    index: Int,
): WrittenDate? {
    val month = MONTHS[text.words[index].text]
    val day = text.words.getOrNull(index + 1)?.let(::dayIn)
    if (month == null || day == null) return null
    val apart = text.between(index, index + 1) !in DAY_MONTH_GAPS || text.startsClock(index + 1)
    val dayOnly = WrittenDate(index..index + 1, day, month, null)
    return if (apart || VerbMonths.isVerb(text, index)) null else withYear(text, dayOnly)
}

// `27` or `27th`.
private fun dayIn(word: Word): Int? {
    val figures = if (ORDINALS.any(word.text::endsWith)) word.text.dropLast(GLUED_ORDINAL) else word.text
    return dayOf(figures)?.takeIf { word.amount == null }
}

// A year after a space or a comma must have four figures: `27 Dec 45` says nothing about a year.
private fun withYear(
    text: MessageText,
    date: WrittenDate,
): WrittenDate {
    val next = date.words.last + 1
    val word = text.words.getOrNull(next)?.takeIf { it.isNumber() && !text.startsClock(next) }
    val year =
        word?.let {
            val gap = text.between(next - 1, next)
            val allowed = gap in YEAR_GAPS || (gap in LONG_YEAR_GAPS && it.text.length == LONG_YEAR)
            if (allowed) yearOf(it.text) else null
        }
    return if (year == null) date else WrittenDate(date.words.first..next, date.day, date.month, year)
}

// Whether the word at [index] is the hour of a time such as `10:30`.
private fun MessageText.startsClock(index: Int): Boolean = index + 1 < words.size && between(index, index + 1) == ":"
