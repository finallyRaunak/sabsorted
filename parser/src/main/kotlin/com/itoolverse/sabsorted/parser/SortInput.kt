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

/** [nearContact] and [wroteTo] use the wider last-10-digits check of RULE-40. */
class SenderFacts(
    val savedContact: Known = Known.UNKNOWN,
    val contactName: String? = null,
    val nearContact: Known = savedContact,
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

/**
 * What an earlier run said, for sorting again (RULE-51).
 *
 * [inSpam] is where the message was before a rule update, a contact change or a restore. It is null when
 * the person has just done something themselves: their older rules and marks then count again, and no
 * automatic pattern runs. [codeProtected] holds in every case.
 *
 * [EarlierResult.inSpam]: the app keeps its stored automatic-spam result when the person did something else.
 */
class EarlierResult(
    val inSpam: Boolean?,
    val codeProtected: Boolean,
    val sortedAt: Instant,
)
