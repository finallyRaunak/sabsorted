// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sender

import com.itoolverse.sabsorted.parser.SenderKind

// The two operator letters and their hyphen.
private const val OPERATOR_PREFIX = 3

/**
 * RULE-61 for a business header, plus and digits for a number, trimmed text with `a` to `z` upper-cased
 * for the rest, null for an empty sender.
 */
fun senderIdentity(sender: String?): String? {
    val name = trimmedSender(sender) ?: return null
    val kind = readSender(name).kind
    val key =
        when (kind) {
            SenderKind.BUSINESS_HEADER -> upperAscii(name.drop(OPERATOR_PREFIX))
            SenderKind.PHONE_NUMBER -> readNumber(name)
            SenderKind.SHORT_CODE -> readNumber(name)?.removePrefix("+")
            SenderKind.UNRECOGNISED_HEADER, SenderKind.UNKNOWN -> upperAscii(name)
        }
    return "${kind.name}:$key"
}

// Full upper-casing would merge different senders, such as a dotless i with i.
private fun upperAscii(text: String): String =
    String(CharArray(text.length) { if (text[it] in 'a'..'z') text[it].uppercaseChar() else text[it] })
