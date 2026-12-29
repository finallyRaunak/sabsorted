// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.FoundCode
import com.itoolverse.sabsorted.parser.text.MessageText
import java.time.Instant
import java.time.ZoneId

/**
 * The codes of a message (section 5 of the sorting rules). It needs nothing but the text, so the
 * quick check and full sorting call the same function and find the same codes.
 */
internal fun findCodes(
    text: MessageText,
    receivedAt: Instant,
    zone: ZoneId,
): CodeResult {
    val finder = CodeChoice(text, receivedAt.atZone(zone).toLocalDate())
    val chosen = finder.choose()
    val words = finder.words
    if (chosen.isEmpty()) return CodeResult(emptyList(), words.hasStrong, null)
    val named = words.unwarned.map { text.words[it.match.first].sentence }.toSet()
    val validities = validitiesOf(text, receivedAt, zone, named, chosen)
    val codes =
        chosen.zip(validities) { code, validity ->
            val label = if (chosen.size > 1) labelOf(text, code, words) else null
            FoundCode(code.value, label, validity.expiresAt, validity.stated)
        }
    return CodeResult(codes, true, purposeOf(text, chosen.first(), words, chosen))
}
