// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import java.time.LocalTime

internal class TimeHit(
    val words: IntRange,
    val time: LocalTime,
)

private const val HALF_DAY = 12

/** The words for a part of the day, and the hour of the clock that each one means. */
internal object DayParts {
    enum class Part { MORNING, NOON, EVENING, NIGHT }

    private const val LAST_NOON_HOUR = 4
    private const val LAST_SMALL_HOUR = 4

    private val WORDS: Map<String, Part> =
        mapOf(
            Part.MORNING to "सुबह सवेरे subah savere",
            Part.NOON to "दोपहर dopahar dopeher",
            Part.EVENING to "शाम sham shaam",
            Part.NIGHT to "रात raat rat",
        ).flatMap { (part, words) -> words.split(" ").map { TextFolding.fold(it) to part } }.toMap()

    fun of(word: String): Part? = WORDS[word]

    fun twelveHour(
        hour: Int,
        afternoon: Boolean,
    ): Int? = if (hour in 1..HALF_DAY) hour % HALF_DAY + if (afternoon) HALF_DAY else 0 else null

    fun hourIn(
        hour: Int,
        part: Part,
    ): Int? {
        if (hour !in 1..HALF_DAY) return hour.takeIf { it in HALF_DAY + 1..LAST_HOUR }
        return when (part) {
            Part.MORNING -> hour.takeIf { it < HALF_DAY }
            Part.NOON -> twelveHour(hour, true).takeIf { hour == HALF_DAY || hour <= LAST_NOON_HOUR }
            Part.EVENING -> twelveHour(hour, true).takeIf { hour < HALF_DAY }
            Part.NIGHT -> twelveHour(hour, hour > LAST_SMALL_HOUR && hour < HALF_DAY)
        }
    }
}

// `शाम को 7 बजे`.
private val LINKING = setOf("ko", TextFolding.fold("को"))
private val OCLOCK = setOf("baje", TextFolding.fold("बजे"))
private val MERIDIEMS = setOf("am", "pm")

private const val LAST_HOUR = 23
private const val LAST_MINUTE = 59
private const val MINUTE_FIGURES = 2

/** A number that may be a time: its words, and what is written after it. */
private class Clock(
    val last: Int,
    val hour: Int,
    val minute: Int?,
    val suffix: String,
)

private object Markers {
    // Null when [glued], what is written onto the number, is no marker.
    fun markerAt(
        text: MessageText,
        at: Int,
        glued: String,
    ): Marker? {
        if (glued.isNotEmpty()) {
            val dotted = dotted(text, glued, at)
            return dotted ?: Marker(glued, at).takeIf { glued in MERIDIEMS }
        }
        val next = text.words.getOrNull(at + 1)?.text
        val apart = next == null || text.between(at, at + 1) !in setOf("", " ")
        val spaced =
            when {
                apart -> null
                next in MERIDIEMS || next in OCLOCK -> Marker(next.orEmpty(), at + 1)
                else -> dotted(text, next.orEmpty(), at + 1)
            }
        return spaced ?: Marker("", at)
    }

    // `p.m.`: [letter] ends the word at [at], and `m` follows its point.
    private fun dotted(
        text: MessageText,
        letter: String,
        at: Int,
    ): Marker? {
        val follows = text.words.getOrNull(at + 1)?.text == "m" && text.between(at, at + 1) == "."
        return if (follows && (letter == "a" || letter == "p")) Marker(letter + "m", at + 1) else null
    }
}

/** The times of a message, in the order of the text. */
internal fun timesIn(text: MessageText): List<TimeHit> {
    val found = ArrayList<TimeHit>()
    var index = 0
    while (index < text.words.size) {
        val hit = clockAt(text, index)?.let { timeOf(text, index, it) }
        if (hit != null) found.add(hit)
        index = hit?.let { it.words.last + 1 } ?: (index + 1)
    }
    return found
}

private fun timeOf(
    text: MessageText,
    first: Int,
    clock: Clock,
): TimeHit? {
    val partAt = dayPartBefore(text, first)
    val part = partAt?.let { DayParts.of(text.words[it].text) }
    val words = (partAt ?: first)..clock.last
    return hourOf(clock, part)?.let { TimeHit(words, LocalTime.of(it, clock.minute ?: 0)) }
}

/** `am`, `pm` or `बजे` after a number, and the last word of it; [word] is empty when there is none. */
private class Marker(
    val word: String,
    val last: Int,
)

private fun hourOf(
    clock: Clock,
    part: DayParts.Part?,
): Int? {
    val suffix = clock.suffix
    return when {
        suffix in MERIDIEMS -> DayParts.twelveHour(clock.hour, suffix == "pm")

        part != null && (suffix in OCLOCK || clock.minute != null) -> DayParts.hourIn(clock.hour, part)

        // Without a part of the day, `बजे` does not say morning or evening.
        suffix in OCLOCK -> clock.hour.takeIf { it in HALF_DAY + 1..LAST_HOUR }

        else -> clock.hour.takeIf { clock.minute != null && it <= LAST_HOUR }
    }
}

// `7`, `7pm`, `7.30` and `7:30`, the last perhaps with seconds.
private fun clockAt(
    text: MessageText,
    index: Int,
): Clock? {
    val word = text.words[index]
    val figures = word.text.takeWhile { it in '0'..'9' || it == '.' }
    val suffix = word.text.substring(figures.length)
    return when {
        word.amount != null || joinedByColon(text, index - 1) -> null
        !joinedByColon(text, index) -> plainClock(text, index, figures, suffix)
        suffix.isEmpty() -> colonClock(text, index, figures)
        else -> null
    }
}

private fun plainClock(
    text: MessageText,
    index: Int,
    figures: String,
    suffix: String,
): Clock? {
    val parts = figures.split('.')
    val hour = parts[0].takeIf { it.length in 1..2 }?.toIntOrNull()
    val minute = parts.getOrNull(1)?.let(::minuteOf)
    val wellFormed = parts.size == 1 || (parts.size == 2 && minute != null)
    val marker = Markers.markerAt(text, index, suffix)
    // A time with a point needs `am`, `pm` or `बजे`; on its own `7.30` is a number.
    val bare = parts.size > 1 && marker?.word.isNullOrEmpty()
    val valid = hour != null && wellFormed && marker != null && !bare
    return if (valid) Clock(marker!!.last, hour!!, minute, marker.word) else null
}

private fun colonClock(
    text: MessageText,
    index: Int,
    hours: String,
): Clock? {
    val hour = hours.takeIf { it.length in 1..2 }?.toIntOrNull()
    val word = text.words[index + 1].text
    val figures = word.takeWhile { it in '0'..'9' }
    val suffix = word.substring(figures.length)
    val minute = minuteOf(figures)
    var last = index + 1
    if (joinedByColon(text, last)) {
        if (minuteOf(text.words[last + 1].text) == null || joinedByColon(text, last + 1)) return null
        last++
    }
    val marker = Markers.markerAt(text, last, suffix)
    val valid = hour != null && minute != null && marker != null
    return if (valid) Clock(marker!!.last, hour!!, minute, marker.word) else null
}

private fun minuteOf(figures: String): Int? =
    figures.takeIf { it.length == MINUTE_FIGURES }?.toIntOrNull()?.takeIf { it <= LAST_MINUTE }

// Whether the words at [left] and after it are two numbers with a colon between.
private fun joinedByColon(
    text: MessageText,
    left: Int,
): Boolean =
    left >= 0 &&
        left + 1 < text.words.size &&
        text.between(left, left + 1) == ":" &&
        text.words[left]
            .text
            .last()
            .isDigit() &&
        text.words[left + 1]
            .text
            .first()
            .isDigit()

private fun dayPartBefore(
    text: MessageText,
    index: Int,
): Int? {
    var at = index - 1
    if (at >= 0 && text.words[at].text in LINKING) at--
    val found =
        at >= 0 && DayParts.of(text.words[at].text) != null && text.words[at].sentence == text.words[index].sentence
    return if (found) at else null
}
