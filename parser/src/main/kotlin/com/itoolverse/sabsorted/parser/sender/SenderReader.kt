// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Reads the shape of a sender name (RULE-10 to 13). It says nothing about who sent the message.
@file:Suppress("MatchingDeclarationName") // Named for the reading; the class is only what it returns.

package com.itoolverse.sabsorted.parser.sender

import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.SenderCheck
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.TextFolding

internal class SenderName(
    val kind: SenderKind,
    val type: MessageType,
    /** Letter case kept, for RULE-14. */
    val code: String?,
)

// ASCII letters only, so that a look-alike letter of another script never makes a business header.
private val BUSINESS_HEADER = Regex("[A-Za-z]{2}-([A-Za-z0-9]{3,11})(?:-([PSTGpstg]))?")

private const val SHORT_CODE_DIGITS = 8
private const val NUMBER_SEPARATORS = "-.()"
private const val DECIMAL = 10

internal fun readSender(sender: String?): SenderName {
    val name = normalisedSender(sender) ?: return other(SenderKind.UNKNOWN)
    val header = BUSINESS_HEADER.matchEntire(name)?.destructured
    return if (header == null) {
        other(kindWithoutHeader(name))
    } else {
        val (code, ending) = header
        SenderName(SenderKind.BUSINESS_HEADER, messageType(ending), code)
    }
}

private fun kindWithoutHeader(name: String): SenderKind {
    val digits = digitsIfNumber(name)
    return when {
        digits == null -> SenderKind.UNRECOGNISED_HEADER
        digits <= SHORT_CODE_DIGITS -> SenderKind.SHORT_CODE
        else -> SenderKind.PHONE_NUMBER
    }
}

/** [mismatch] is the `SENDER_MISMATCH` warning of RULE-41. */
internal fun senderCheck(
    kind: SenderKind,
    mismatch: Boolean,
): SenderCheck? =
    when (kind) {
        SenderKind.BUSINESS_HEADER -> SenderCheck.RECOGNISED
        SenderKind.PHONE_NUMBER -> SenderCheck.MISMATCH.takeIf { mismatch }
        SenderKind.UNRECOGNISED_HEADER, SenderKind.SHORT_CODE, SenderKind.UNKNOWN -> SenderCheck.UNKNOWN_FORMAT
    }

/**
 * The sender without spaces around it and with ASCII digits, or null when it shows nothing.
 * Invisible characters inside a name stay, so that they cannot make it pass for another one.
 */
internal fun normalisedSender(sender: String?): String? {
    if (sender == null || sender.all(::isUnseen)) return null
    val trimmed = sender.trim { TextFolding.isSpace(it.code) }
    val out = StringBuilder(trimmed.length)
    var i = 0
    while (i < trimmed.length) {
        val point = trimmed.codePointAt(i)
        i += Character.charCount(point)
        val digit = if (Character.isDigit(point)) Character.digit(point, DECIMAL) else -1
        if (digit >= 0) out.append(digit) else out.appendCodePoint(point)
    }
    return out.toString()
}

private fun isUnseen(char: Char): Boolean =
    TextFolding.isSpace(char.code) || char.isISOControl() || char.category == CharCategory.FORMAT

private fun other(kind: SenderKind) = SenderName(kind, MessageType.NONE, code = null)

private fun messageType(ending: String): MessageType =
    when (ending.uppercase()) {
        "P" -> MessageType.PROMOTIONAL
        "S" -> MessageType.SERVICE
        "T" -> MessageType.TRANSACTIONAL
        "G" -> MessageType.GOVERNMENT
        else -> MessageType.NONE
    }

// The number of digits, when the name is digits with separators and at most a leading plus (RULE-10).
private fun digitsIfNumber(name: String): Int? {
    var digits = 0
    for (at in name.indices) {
        val char = name[at]
        when {
            char in '0'..'9' -> digits++
            char == '+' && at == 0 -> Unit
            char in NUMBER_SEPARATORS || TextFolding.isSpace(char.code) -> Unit
            else -> return null
        }
    }
    return digits.takeIf { it > 0 }
}
