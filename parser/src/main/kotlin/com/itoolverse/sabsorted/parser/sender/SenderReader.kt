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

// Besides spaces: ASCII marks, the dashes U+2010 to U+2015, the minus sign, and fullwidth hyphen and brackets.
private const val NUMBER_SEPARATORS =
    "-.()[]/\u2010\u2011\u2012\u2013\u2014\u2015\u2212\uFF0D\uFF08\uFF09"
private const val PLUS_SIGNS = "+\uFF0B"
private const val DECIMAL = 10

internal fun readSender(sender: String?): SenderName {
    val name = trimmedSender(sender) ?: return other(SenderKind.UNKNOWN)
    val header = BUSINESS_HEADER.matchEntire(name)?.destructured
    return if (header == null) {
        other(kindWithoutHeader(name))
    } else {
        val (code, ending) = header
        SenderName(SenderKind.BUSINESS_HEADER, messageType(ending), code)
    }
}

private fun kindWithoutHeader(name: String): SenderKind {
    val number = readNumber(name)
    return when {
        number == null -> SenderKind.UNRECOGNISED_HEADER
        number.removePrefix("+").length <= SHORT_CODE_DIGITS -> SenderKind.SHORT_CODE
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
 * The sender without spaces around it, or null when it shows nothing. Nothing else changes, so that
 * invisible characters and digits of other scripts cannot make a name pass for another one.
 */
internal fun trimmedSender(sender: String?): String? =
    sender?.takeUnless { it.all(::isUnseen) }?.trim { TextFolding.isSpace(it.code) }

private fun isUnseen(char: Char): Boolean =
    TextFolding.isSpace(char.code) || char.isISOControl() || char.category == CharCategory.FORMAT

/**
 * The number a name writes, as ASCII digits with at most a leading plus, or null when it is not a number
 * (RULE-10). Phones wrap numbers in direction marks, so invisible characters are skipped here.
 */
internal fun readNumber(name: String): String? {
    val out = StringBuilder(name.length)
    var digits = 0
    var i = 0
    while (i < name.length) {
        val point = name.codePointAt(i)
        i += Character.charCount(point)
        if (Character.isDigit(point)) {
            out.append(Character.digit(point, DECIMAL))
            digits++
        } else if (isPlus(point) && out.isEmpty()) {
            out.append('+')
        } else if (!isIgnoredInNumber(point)) {
            return null
        }
    }
    return out.toString().takeIf { digits > 0 }
}

private fun isPlus(point: Int): Boolean = Character.isBmpCodePoint(point) && point.toChar() in PLUS_SIGNS

private fun isIgnoredInNumber(point: Int): Boolean {
    val type = Character.getType(point)
    return TextFolding.isSpace(point) ||
        type == Character.CONTROL.toInt() ||
        type == Character.FORMAT.toInt() ||
        (Character.isBmpCodePoint(point) && point.toChar() in NUMBER_SEPARATORS)
}

private fun other(kind: SenderKind) = SenderName(kind, MessageType.NONE, code = null)

private fun messageType(ending: String): MessageType =
    when (ending.uppercase()) {
        "P" -> MessageType.PROMOTIONAL
        "S" -> MessageType.SERVICE
        "T" -> MessageType.TRANSACTIONAL
        "G" -> MessageType.GOVERNMENT
        else -> MessageType.NONE
    }
