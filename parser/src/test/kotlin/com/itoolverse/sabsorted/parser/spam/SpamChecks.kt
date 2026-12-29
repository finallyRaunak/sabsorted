// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.money.findMovement
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.callBackNumbersIn
import com.itoolverse.sabsorted.parser.text.linksIn
import org.junit.jupiter.api.Assertions.assertEquals

internal val STRANGER = SenderFacts(savedContact = Known.NO, nearContact = Known.NO, wroteTo = Known.NO)

internal fun patternOf(body: String): SpamFinding? {
    val text = MessageText.of(body)
    return findPattern(text, linksIn(text), callBackNumbersIn(text).isNotEmpty())?.finding
}

internal fun matches(
    finding: SpamFinding,
    vararg bodies: String,
) = bodies.forEachIndexed { case, body -> assertEquals(finding, patternOf(body), "case $case") }

internal fun noMatch(vararg bodies: String) =
    bodies.forEachIndexed { case, body -> assertEquals(null, patternOf(body), "case $case") }

internal fun warningsOf(
    body: String,
    kind: SenderKind = SenderKind.PHONE_NUMBER,
    facts: SenderFacts = STRANGER,
    namesBrand: Boolean = false,
): Set<Warning> {
    val text = MessageText.of(body)
    val links = linksIn(text)
    val pattern = findPattern(text, links, callBackNumbersIn(text).isNotEmpty())
    val input = WarningInput(kind, facts, findMovement(text, kind), pattern, namesBrand)
    return findWarnings(text, links, input)
}
