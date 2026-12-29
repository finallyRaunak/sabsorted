// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.user.SenderCorrectionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category

/** The person's rules, lists and corrections at one moment. The notes on single messages are read apart. */
class DecisionSnapshot(
    val lastChange: Long,
    senderRules: List<SenderRuleRow>,
    corrections: List<SenderCorrectionRow>,
    spamRules: List<SpamRuleRow>,
    /** When derived.db was last found lost, or null. */
    val derivedLostAt: Long?,
    /** Whether a SIM of another country is in the phone. */
    val anyAbroad: Boolean,
) {
    private val live = spamRules.filter { it.removedAt == null }
    private val lists =
        senderRules
            .filter { it.removedAt == null }
            .groupBy(
                { it.list },
                { it.senderKey },
            ).mapValues { it.value.toSet() }
    private val bySender = corrections.groupBy { it.senderKey }
    private val senderSpamRules = live.filter { it.ruleType == SpamRuleType.SENDER }.associateBy { it.value }

    /** The word rules in force. */
    val wordRules: List<SpamRuleRow> = live.filter { it.ruleType == SpamRuleType.WORDS }

    /** The newest change of a word rule in force, 0 without one. */
    val wordRulesSeq: Long = wordRules.maxOfOrNull { it.changeSeq } ?: 0

    private val wordRulesById = wordRules.associateBy { it.id }

    fun isListed(
        senderKey: String?,
        list: SenderList,
    ): Boolean = senderKey != null && lists[list]?.contains(senderKey) == true

    fun senderSpamRule(senderKey: String): SpamRuleRow? = senderSpamRules[senderKey]

    fun wordRule(id: Long): SpamRuleRow? = wordRulesById[id]

    /** The category chosen for this sender that was in force at [atMs]. */
    fun correctionAt(
        senderKey: String,
        atMs: Long,
    ): Category? =
        bySender[senderKey]
            .orEmpty()
            .filter { correction ->
                val removedAt = correction.removedAt
                correction.createdAt < atMs && (removedAt == null || removedAt > atMs)
            }.maxByOrNull { it.createdAt }
            ?.category
}

suspend fun UserDatabase.snapshot(anyAbroad: Boolean): DecisionSnapshot =
    withWriteTransaction {
        val info = dao().info()
        DecisionSnapshot(
            info?.lastChange ?: 0,
            dao().senderRules(),
            dao().corrections(),
            dao().spamRules(),
            info?.derivedLostAt,
            anyAbroad,
        )
    }
