// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sender

import com.itoolverse.sabsorted.parser.SenderKind

// The two operator letters and their hyphen.
private const val OPERATOR_PREFIX = 3

/** RULE-61 for a business header, trimmed and upper-cased text for the rest, null for an empty sender. */
fun senderIdentity(sender: String?): String? {
    val name = normalisedSender(sender) ?: return null
    val kind = readSender(name).kind
    val key =
        when (kind) {
            SenderKind.BUSINESS_HEADER -> name.drop(OPERATOR_PREFIX).uppercase()
            SenderKind.PHONE_NUMBER -> name.filter { it == '+' || it in '0'..'9' }
            SenderKind.SHORT_CODE -> name.filter { it in '0'..'9' }
            SenderKind.UNRECOGNISED_HEADER, SenderKind.UNKNOWN -> name.uppercase()
        }
    return "${kind.name}:$key"
}
