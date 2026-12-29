// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet

// Short enough for one SMS in either script.
private const val ONE_PART = 60
private const val LAST_ASCII = 127
private val DEVANAGARI = '\u0900'..'\u097F'

/**
 * A made-up text from the practice set, in Hindi or plain English, that `count` says takes
 * [parts] SMS.
 */
internal fun labText(
    hindi: Boolean,
    parts: Int,
    count: (String) -> Int,
): String {
    val source =
        PracticeSet.all.map { it.sms.body }.first { body ->
            val script = if (hindi) body.any { it in DEVANAGARI } else body.all { it.code <= LAST_ASCII }
            script && (hindi || body.length >= ONE_PART)
        }
    if (parts <= 1) return source.take(ONE_PART)
    var text = source
    while (count(text) < parts) text = "$text $source"
    while (count(text) > parts) text = text.dropLast(1)
    return text
}
