// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull

internal fun find(
    body: String,
    sender: SenderKind = SenderKind.BUSINESS_HEADER,
) = findMovement(MessageText.of(body), sender)

internal fun moves(
    direction: MoneyDirection,
    vararg bodies: String,
    sender: SenderKind = SenderKind.BUSINESS_HEADER,
) = bodies.forEachIndexed { case, body -> assertEquals(direction, find(body, sender)?.direction, "case $case") }

internal fun still(
    vararg bodies: String,
    sender: SenderKind = SenderKind.BUSINESS_HEADER,
) = bodies.forEachIndexed { case, body -> assertNull(find(body, sender), "case $case") }

internal fun amountOf(body: String): Long? {
    val text = MessageText.of(body)
    val movement = findMovement(text, SenderKind.BUSINESS_HEADER) ?: return null
    return text.words[movement.amount].amount?.paise
}
