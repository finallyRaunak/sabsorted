// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.MadeUpSms
import java.time.LocalDate

/** [OTHER] is for a message in a third script. Counts per language are asked of the other three only. */
enum class Language { ENGLISH, HINDI, HINGLISH, OTHER }

/** The kinds of alert that every made-up bank sends. */
enum class BankAlert { DEBIT, CREDIT, CARD_SPEND, UPI, ATM, BALANCE, LOW_BALANCE, BILL_DUE, OTP }

enum class SenderKind { PHONE_NUMBER, BUSINESS_HEADER, SHORT_CODE, UNRECOGNISED_HEADER, UNKNOWN }

enum class ExpectedCategory { PEOPLE, MONEY, ORDERS, OFFERS, OTP, GENERAL }

/** What the phone knows about the sender. [UNKNOWN] is for when contacts cannot be read. */
enum class Contact { SAVED, NOT_SAVED, UNKNOWN }

/** A made-up message and what sorting is expected to make of it. */
class LabelledSms(
    val id: String,
    val sms: MadeUpSms,
    val language: Language,
    /** Name of the wording family. No family appears in both sets. */
    val shape: String,
    val category: ExpectedCategory,
    val expected: Expected,
    /** Set on the alerts of a bank family. */
    val alert: BankAlert? = null,
    val contact: Contact = Contact.NOT_SAVED,
    /** True when the person wrote to this sender before. */
    val wroteTo: Boolean = false,
) {
    override fun toString(): String = "LabelledSms($id, content hidden)"
}

/**
 * What should be read from a message. A value that the message does not state is left out.
 */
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
    /** True when the message has a code, or clearly speaks of one that cannot be read. */
    val codeProtected: Boolean = codes.isNotEmpty(),
    /** How many minutes the message says its code lasts. Null when it states none, or nobody labelled it. */
    val validMinutes: Int? = null,
    /** The minutes of each code that lasts otherwise than [validMinutes] says. */
    val minutesByCode: Map<String, Int> = emptyMap(),
    /** The kinds of warning expected. Empty with [suspicious] set when nobody labelled the kind. */
    val warnings: Set<Warning> = emptySet(),
) {
    override fun toString(): String = "Expected(content hidden)"
}
