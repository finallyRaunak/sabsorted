// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What the sorter is given (RULE-1). No class here is a data class: a generated toString would
// put message text, numbers or names into logs.

package com.itoolverse.sabsorted.parser

import java.time.Instant
import java.time.ZoneId

class IncomingMessage(
    val sender: String?,
    val body: String,
    val receivedAt: Instant,
    val zone: ZoneId,
)

enum class Known { YES, NO, UNKNOWN }

/**
 * [nearContact] and [wroteTo] use the wider last-10-digits check of RULE-40. Left out, [nearContact] is not
 * known unless the contact is saved: an exact match that found nothing says nothing about the wider one.
 */
class SenderFacts(
    val savedContact: Known = Known.UNKNOWN,
    val nearContact: Known = if (savedContact == Known.YES) Known.YES else Known.UNKNOWN,
    val wroteTo: Known = Known.UNKNOWN,
)

sealed interface SpamRule {
    val createdAt: Instant
}

/** [sender] is the raw sender text; it is compared by sender identity (RULE-61). */
class SenderSpamRule(
    val sender: String,
    override val createdAt: Instant,
) : SpamRule

class WordSpamRule(
    val words: List<String>,
    override val createdAt: Instant,
) : SpamRule

@Suppress("LongParameterList") // One value for each kind of decision a person can make.
class PersonDecisions(
    val blocked: Boolean = false,
    val trusted: Boolean = false,
    val markedSpamAt: Instant? = null,
    val notSpamAt: Instant? = null,
    val senderNotSpam: Boolean = false,
    val spamRules: List<SpamRule> = emptyList(),
    val moves: Moves = Moves(),
)

class Moves(
    val message: Category? = null,
    val sender: Category? = null,
)

/** Where an already sorted message was, or why it is sorted again. */
enum class EarlierPlace {
    /** Shown, before a rule update, a contact change or a restore. No older rule hides it. */
    SHOWN,

    /** In Spam, before one of the same. */
    SPAM,

    /** The person has just done something themselves: their rules and marks count again. */
    JUST_ACTED,
}

/**
 * What an earlier run said, for sorting again (RULE-51). [codeProtected] holds in every case.
 * [Warning.POSSIBLE_SCAM] hides nothing, so it is worked out afresh each time.
 */
class EarlierResult(
    val place: EarlierPlace,
    val codeProtected: Boolean,
    val sortedAt: Instant,
)
