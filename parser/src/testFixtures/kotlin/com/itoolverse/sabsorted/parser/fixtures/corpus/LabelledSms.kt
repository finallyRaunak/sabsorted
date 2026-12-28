// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.MadeUpSms
import java.time.LocalDate

enum class Language { ENGLISH, HINDI, HINGLISH }

enum class SenderKind { PHONE_NUMBER, BUSINESS_HEADER, SHORT_CODE, UNRECOGNISED_HEADER, UNKNOWN }

enum class ExpectedCategory { PEOPLE, MONEY, ORDERS, OFFERS, OTP, GENERAL }

/** A made-up message and what sorting is expected to make of it. */
class LabelledSms(
    val id: String,
    val sms: MadeUpSms,
    val language: Language,
    /** Name of the wording family. No family appears in both sets. */
    val shape: String,
    val category: ExpectedCategory,
    val expected: Expected,
) {
    override fun toString(): String = "LabelledSms($id, content hidden)"
}

/**
 * What should be read from a message. A value that the message does not state is left out.
 */
@Suppress("LongParameterList") // One value for each thing a message can state.
class Expected(
    /** One-time codes, written with the digits 0 to 9 even when the message uses other digits. */
    val codes: List<String> = emptyList(),
    /**
     * The main amount: what moved or is due, or the balance in a balance message.
     * Otherwise the first amount stated. Null when the message states none.
     */
    val amountPaise: Long? = null,
    /** The other side of a payment, when the message names it. */
    val payee: String? = null,
    val transactionDate: LocalDate? = null,
    val dueDate: LocalDate? = null,
    /** False means the message must never be put in spam automatically. */
    val mayBeSpam: Boolean = false,
    /** True when a warning is expected. */
    val suspicious: Boolean = false,
) {
    override fun toString(): String = "Expected(content hidden)"
}
