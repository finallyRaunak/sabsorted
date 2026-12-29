// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding
import com.itoolverse.sabsorted.parser.text.TimeHit
import com.itoolverse.sabsorted.parser.text.timesIn
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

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

internal fun validityOf(
    text: MessageText,
    receivedAt: Instant,
    zone: ZoneId,
): CodeValidity {
    val stated = lengthStated(text)?.let(receivedAt::plus) ?: timeStated(text, receivedAt, zone)
    return if (stated == null) CodeValidity(receivedAt.plus(UNSTATED), false) else CodeValidity(stated, true)
}

private fun lengthStated(text: MessageText): Duration? {
    val led = LEADS.all(text).firstNotNullOfOrNull { durationAt(text, it.last + 1)?.second }
    return led ?: text.words.indices.firstNotNullOfOrNull { at ->
        durationAt(text, at)?.takeIf { TAILS.at(text, it.first) != null }?.second
    }
}

// The length written at [at], as `10 minutes` or `10mins`, and the index of the word after it.
private fun durationAt(
    text: MessageText,
    at: Int,
): Pair<Int, Duration>? {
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
    val length = if (number == null || unit == null) Duration.ZERO else Duration.ofSeconds(number * unit)
    val next = if (glued.isEmpty()) at + 2 else at + 1
    return (next to length).takeIf { !length.isZero && length <= LONGEST }
}

// `valid till 14:30`: the first such time after arrival.
private fun timeStated(
    text: MessageText,
    receivedAt: Instant,
    zone: ZoneId,
): Instant? {
    val times = timesIn(text)
    val hit = times.firstOrNull { isLimit(text, it) } ?: return null
    val day = receivedAt.atZone(zone).toLocalDate()
    val today = day.atTime(hit.time).atZone(zone).toInstant()
    return if (today.isAfter(receivedAt)) {
        today
    } else {
        day
            .plusDays(1)
            .atTime(hit.time)
            .atZone(zone)
            .toInstant()
    }
}

private fun isLimit(
    text: MessageText,
    time: TimeHit,
): Boolean {
    val first = time.words.first
    val led = (first - UNTIL_REACH until first).any { UNTIL.at(text, it)?.last == first - 1 }
    return led || UNTIL_AFTER.at(text, time.words.last + 1) != null
}

private const val UNTIL_REACH = 3
