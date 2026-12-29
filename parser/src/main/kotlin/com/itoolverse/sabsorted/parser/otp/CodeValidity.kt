// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.RelativeDay
import com.itoolverse.sabsorted.parser.text.TextFolding
import com.itoolverse.sabsorted.parser.text.TimeHit
import com.itoolverse.sabsorted.parser.text.datesIn
import com.itoolverse.sabsorted.parser.text.timesIn
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import java.util.TreeSet

/** How long Copy stays (RULE-21). */
internal class CodeValidity(
    val expiresAt: Instant,
    val stated: Boolean,
)

private const val MINUTE = 60L
private const val HOUR = 60 * MINUTE
private const val UNSTATED_HOURS = 24L
private const val LONGEST_DAYS = 30L
private val UNSTATED = Duration.ofHours(UNSTATED_HOURS)
private val LONGEST = Duration.ofDays(LONGEST_DAYS)

private val UNITS: Map<String, Long> =
    listOf(
        1L to "seconds second secs sec सेकंड",
        MINUTE to "minutes minute mins min minat मिनट",
        HOUR to "hours hour hrs hr ghante ghanta घंटे घंटा",
    ).flatMap { (seconds, names) -> names.split(' ').map { TextFolding.fold(it) to seconds } }.toMap()

// The words that the number of units follows.
private val LEADS =
    Phrases(
        "valid for",
        "valid for the next",
        "valid for next",
        "valid only for",
        "valid upto",
        "valid up to",
        "valid only upto",
        "expires in",
        "expire in",
        "valid for only",
    )

// The words that follow the number and its unit.
private val TAILS =
    Phrases(
        "के लिए मान्य",
        "के लिए वैध",
        "तक मान्य",
        "तक वैध",
        "tak valid",
        "ke liye valid",
    )

private val UNTIL = Phrases("valid till", "valid until", "valid upto", "valid up to", "not valid after", "expires at")
private val UNTIL_AFTER = Phrases("तक मान्य", "तक वैध", "tak valid")
private const val LONGEST_NUMBER = 6

/**
 * One lifetime for each of [codes], in their order. [codeSentences] are those with a code word: a length
 * there wins over one elsewhere.
 */
internal fun validitiesOf(
    text: MessageText,
    receivedAt: Instant,
    zone: ZoneId,
    codeSentences: Set<Int>,
    codes: List<Candidate>,
): List<CodeValidity> {
    val lengths = lengthsStated(text)
    val time by lazy { timeStated(text, receivedAt, zone) }
    val own = if (codes.size > 1) OwnLengths(text, lengths, codes) else null
    return codes.map { code ->
        val length = if (own != null) own.of(code) else anyLength(text, lengths, codeSentences)
        val stated = length?.let(receivedAt::plus) ?: time
        if (stated == null) CodeValidity(receivedAt.plus(UNSTATED), false) else CodeValidity(stated, true)
    }
}

/** A length and the word it is written at. */
private class Stated(
    val at: Int,
    val length: Duration,
)

private fun lengthsStated(text: MessageText): List<Stated> {
    val led =
        LEADS.all(text).mapNotNull { lead ->
            durationAt(text, lead.last + 1)?.let { Stated(lead.first, it.second) }
        }
    val tailed =
        text.words.indices.mapNotNull { at ->
            durationAt(text, at)?.takeIf { TAILS.at(text, it.first) != null }?.let { Stated(at, it.second) }
        }
    return led + tailed
}

private fun anyLength(
    text: MessageText,
    lengths: List<Stated>,
    codeSentences: Set<Int>,
): Duration? = (lengths.firstOrNull { text.words[it.at].sentence in codeSentences } ?: lengths.firstOrNull())?.length

// For several codes: its own sentence first, the length after the code before one in front of it. Without
// one there, a sentence that names no code: the one after this code and before the next, or else any such.
// Read once, as a message may hold many codes and many lengths.
private class OwnLengths(
    private val text: MessageText,
    lengths: List<Stated>,
    codes: List<Candidate>,
) {
    private val starts = TreeSet(codes.map { it.first })
    private val bySentence = lengths.sortedBy { it.at }.groupBy { sentence(it.at) }
    private val apart: TreeMap<Int, Stated>
    private val anyApart: Stated?

    init {
        val named = starts.map(::sentence).toSet()
        val free = lengths.filter { sentence(it.at) !in named }
        apart = TreeMap(free.associateBy { it.at })
        anyApart = free.firstOrNull()
    }

    fun of(code: Candidate): Duration? {
        val own = bySentence[sentence(code.first)]
        val following = apart.higherEntry(code.last)?.value
        val next = starts.higher(code.last) ?: text.words.size
        val found =
            own?.let { lengths -> lengths.firstOrNull { it.at > code.last } ?: lengths.first() }
                ?: following?.takeIf { it.at < next }
                ?: anyApart
        return found?.length
    }

    private fun sentence(at: Int) = text.words[at].sentence
}

private val JOINS = setOf("and", "aur", TextFolding.fold("और"), "&")

// `2 hours 30 minutes`: a smaller unit that follows adds to the first.
private fun durationAt(
    text: MessageText,
    at: Int,
): Pair<Int, Duration>? {
    val first = unitAt(text, at) ?: return null
    val next = first.next + if (text.words.getOrNull(first.next)?.text in JOINS) 1 else 0
    val second =
        unitAt(text, next)?.takeIf {
            it.unit < first.unit && text.words[next].sentence == text.words[at].sentence
        }
    val length = first.length + (second?.length ?: Duration.ZERO)
    return ((second ?: first).next to length).takeIf { length <= LONGEST }
}

private class Length(
    val next: Int,
    val length: Duration,
    val unit: Long,
)

// The length written at [at], as `10 minutes` or `10mins`, and the index of the word after it.
private fun unitAt(
    text: MessageText,
    at: Int,
): Length? {
    val word =
        text.words
            .getOrNull(at)
            ?.takeIf { it.amount == null }
            ?.text
            .orEmpty()
    val figures = word.takeWhile { it in '0'..'9' }
    val glued = word.substring(figures.length)
    val number = figures.takeIf { it.length <= LONGEST_NUMBER }?.toLongOrNull()
    val unit =
        UNITS[
            glued.ifEmpty {
                text.words
                    .getOrNull(at + 1)
                    ?.text
                    .orEmpty()
            },
        ]
    if (number == null || number == 0L || unit == null) return null
    val next = if (glued.isEmpty()) at + 2 else at + 1
    return Length(next, Duration.ofSeconds(number * unit), unit)
}

// `valid till 14:30`: the first such time after arrival, unless a day is named beside it.
private fun timeStated(
    text: MessageText,
    receivedAt: Instant,
    zone: ZoneId,
): Instant? {
    val day = receivedAt.atZone(zone).toLocalDate()
    val dates = datesIn(text, day)
    val (hit, named) =
        timesIn(text)
            .map { it to dayBeside(text, dates, it.words) }
            .firstOrNull { (time, named) -> isLimit(text, time.words, named) }
            ?.takeUnless { it.second.unsure } ?: return null
    val date = named.date
    val first = (date?.let { dayOf(it, day) } ?: day).atTime(hit.time).atZone(zone).toInstant()
    val end =
        when {
            first.isAfter(receivedAt) -> {
                first
            }

            date == null -> {
                day
                    .plusDays(1)
                    .atTime(hit.time)
                    .atZone(zone)
                    .toInstant()
            }

            else -> {
                null
            }
        }
    return end?.takeIf { Duration.between(receivedAt, it) <= LONGEST }
}

// `kal` beside an end that is still to come is tomorrow.
private fun dayOf(
    hit: DateHit,
    arrival: LocalDate,
): LocalDate = if (hit.relative == RelativeDay.KAL) arrival.plusDays(1) else hit.date

/** The day named beside a time: [unsure] when one is named that cannot be read. */
private class Day(
    val date: DateHit?,
    val before: Boolean,
    val unsure: Boolean,
)

// What may stand between a time and its day: `18:30 hrs on 30 Dec`, `tomorrow at 6 pm`.
private val AFTER_TIME = setOf("on", "hrs", "ist")
private val BEFORE_TIME = setOf("at", "ko", TextFolding.fold("को"))
private val OTHER_DAYS =
    (
        "monday tuesday wednesday thursday friday saturday sunday next day parso " +
            "सोमवार मंगलवार बुधवार गुरुवार शुक्रवार शनिवार रविवार अगले परसों"
    ).split(' ')
        .map(TextFolding::fold)
        .toSet()
private val ORDINALS = listOf("st", "nd", "rd", "th")

private fun dayBeside(
    text: MessageText,
    dates: List<DateHit>,
    time: IntRange,
): Day {
    val sentence = text.words[time.first].sentence

    fun word(at: Int) =
        text.words
            .getOrNull(at)
            ?.takeIf { it.sentence == sentence }
            ?.text

    var after = time.last + 1
    var on = false
    while (word(after) in AFTER_TIME) on = word(after++) == "on" || on
    var before = time.first - 1
    while (word(before) in BEFORE_TIME) before--
    val later = dates.firstOrNull { it.words.first == after && word(after) != null }
    val earlier = dates.firstOrNull { it.words.last == before && word(before) != null }
    val next = word(after).orEmpty()
    val numbered = next.firstOrNull()?.isDigit() == true && (on || ORDINALS.any(next::endsWith))
    val unsure = later == null && (numbered || next in OTHER_DAYS || word(before) in OTHER_DAYS)
    return Day(later ?: earlier, later == null && earlier != null, unsure)
}

private fun isLimit(
    text: MessageText,
    time: IntRange,
    day: Day,
): Boolean {
    // `valid till 30 Dec 18:30`: the day stands between the words and the time.
    val first =
        day.date
            ?.takeIf { day.before }
            ?.words
            ?.first ?: time.first
    val led = (first - UNTIL_REACH until first).any { UNTIL.at(text, it)?.last == first - 1 }
    return led || UNTIL_AFTER.at(text, time.last + 1) != null
}

private const val UNTIL_REACH = 3
