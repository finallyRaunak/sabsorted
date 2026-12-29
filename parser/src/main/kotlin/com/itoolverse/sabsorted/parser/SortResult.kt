// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What the sorter says about a message (RULE-2). No class here is a data class: a generated
// toString would put what was read from a message into logs.

package com.itoolverse.sabsorted.parser

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

enum class Category { PEOPLE, MONEY, ORDERS, OFFERS, OTP, GENERAL }

enum class Placement { INBOX, SPAM, BLOCKED }

/** The codes of RULE-15, in the order of the rules. */
enum class Reason {
    USER_BLOCKED_SENDER,
    USER_MARKED_SPAM,
    USER_NOT_SPAM,
    USER_TRUSTED_SENDER,
    USER_SPAM_RULE,
    USER_MOVED_MESSAGE,
    USER_MOVED_SENDER,
    SORTING_FAILED,
    SAVED_CONTACT,
    OTP_FOUND,
    REFUND_UPDATE,
    MONEY_MOVED,
    BILL_DUE,
    TRAVEL_UPDATE,
    DELIVERY_UPDATE,
    ORDER_UPDATE,
    ENDING_GOVERNMENT,
    ENDING_PROMOTIONAL,
    OFFER_WORDS,
    SENDER_IN_LIST,
    PERSON_NUMBER,
    NOTHING_MATCHED,
}

/** In the order that decides which one a row shows (RULE-38). */
enum class Tag { CODE, REFUND, DEBIT, CREDIT, DUE, DELIVERY, TRAVEL, GOVERNMENT, OFFER }

enum class Warning { SUSPICIOUS_LINK, SENDER_MISMATCH, POSSIBLE_SCAM }

enum class SenderKind { UNKNOWN, BUSINESS_HEADER, SHORT_CODE, PHONE_NUMBER, UNRECOGNISED_HEADER }

enum class MessageType { PROMOTIONAL, SERVICE, TRANSACTIONAL, GOVERNMENT, NONE }

enum class SenderCheck { RECOGNISED, UNKNOWN_FORMAT, MISMATCH }

enum class MoneyDirection { DEBIT, CREDIT }

/** The two groups of patterns of RULE-40. */
enum class PatternKind { SCAM, BULK }

/** What a pattern found, for "Why is this marked?". */
enum class SpamFinding(
    val kind: PatternKind,
) {
    ACCOUNT_THREAT(PatternKind.SCAM),
    POWER_CUT(PatternKind.SCAM),
    PRIZE(PatternKind.SCAM),
    EASY_MONEY(PatternKind.SCAM),
    APP_FILE(PatternKind.SCAM),
    BETTING(PatternKind.BULK),
    LOANS_OR_CARDS(PatternKind.BULK),
    PROPERTY(PatternKind.BULK),
}

enum class BillKind { BILL, INSTALMENT, CARD, RECHARGE, FEE, OTHER }

class FoundCode(
    val value: String,
    val label: String?,
    val expiresAt: Instant,
    val expiryStated: Boolean,
)

class CodeResult(
    val codes: List<FoundCode>,
    val isProtected: Boolean,
    val purpose: String?,
)

@Suppress("LongParameterList") // One value for each thing a money message can state.
class MoneyDetails(
    val amountPaise: Long?,
    val direction: MoneyDirection?,
    val payee: String?,
    val accountDigits: String?,
    val balancePaise: Long?,
    val availableLimitPaise: Long?,
)

class DateDetails(
    val transactionDate: LocalDate?,
    val transactionDateStated: Boolean,
    val dueDate: LocalDate?,
    val delivery: DeliveryDetails?,
)

class DeliveryDetails(
    val expectedDate: LocalDate?,
    val expectedTime: LocalTime?,
    val delivered: Boolean,
)

class SenderDetails(
    val kind: SenderKind,
    val type: MessageType,
    val check: SenderCheck?,
    val brandId: String?,
    val brandName: String?,
)

/**
 * What fills the `{…}` of the reason sentence. [words] are taken from the message, except that
 * a word rule gives the person's own entry. They are null for [Reason.OTP_FOUND] when the message has no
 * word that can be named, and for [Reason.USER_SPAM_RULE] when the rule is a sender rule: the app then
 * uses a sentence without them.
 */
class Evidence(
    val words: String? = null,
    val bill: BillKind? = null,
)

/** What the rules alone say, before the person's decisions. */
class RuleOutcome(
    val category: Category,
    val reason: Reason,
)

@Suppress("LongParameterList") // The whole result of one message (RULE-2).
class SortResult(
    val category: Category,
    val reason: Reason,
    val evidence: Evidence,
    val placement: Placement,
    val tags: List<Tag>,
    val warnings: Set<Warning>,
    val codes: CodeResult,
    val money: MoneyDetails,
    val dates: DateDetails,
    val sender: SenderDetails,
    val byRules: RuleOutcome,
    /** Not null exactly when [warnings] has [Warning.POSSIBLE_SCAM]. */
    val possibleScam: SpamFinding?,
    val ruleVersion: Int,
)
