// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import java.time.Instant
import java.time.ZoneId

internal val INDIA: ZoneId = ZoneId.of("Asia/Kolkata")

/** 10 November 2026, noon in India. */
internal val ARRIVAL: Instant = Instant.parse("2026-11-10T06:30:00Z")

internal fun found(
    body: String,
    receivedAt: Instant = ARRIVAL,
): CodeResult = findCodes(MessageText.of(body), receivedAt, INDIA)

internal fun values(body: String): List<String> = found(body).codes.map { it.value }

/** Cases are named by their place in the list, so that no failure shows message text. */
internal fun assertCodes(vararg cases: Pair<String, String>) {
    val wrong =
        cases.indices.filter { at ->
            val (body, expected) = cases[at]
            values(body) != expected.split(' ').filter { it.isNotEmpty() }
        }
    assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
}
