// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.ExtractedValueRow
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderCheck
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.SpamFinding

/**
 * What sorting says about one message: the columns of its row that hang on its content alone. The keys, which
 * hang on the country recorded in its note, and the placement columns are added when the row is written.
 */
@Suppress("LongParameterList") // One value for each column.
class SortedFacts(
    val fingerprint: String,
    val exactPrint: String,
    val senderKind: SenderKind?,
    val messageType: MessageType?,
    val senderCheck: SenderCheck?,
    val brandId: String?,
    val ruleCategory: Category,
    val ruleReason: Reason?,
    val ruleWarnings: String,
    val scamFinding: SpamFinding?,
    val codeProtected: Boolean,
    /** Every word rule in force that catches the message, with a comma after each. */
    val wordRuleIds: String,
    val rulesSeq: Long,
    val ruleVersion: Int,
    val sortedAt: Long?,
    val tags: String,
    val contentPrints: String? = null,
) {
    override fun toString() = "SortedFacts(content hidden)"

    companion object {
        /** What a row already holds, for a message that is not sorted again. */
        fun of(
            row: MessageRow,
            wordRuleIds: String,
            rulesSeq: Long,
        ) = SortedFacts(
            row.fingerprint,
            row.exactPrint,
            row.senderKind,
            row.messageType,
            row.senderCheck,
            row.brandId,
            checkNotNull(row.ruleCategory),
            row.ruleReason,
            row.ruleWarnings,
            row.scamFinding,
            row.codeProtected,
            wordRuleIds,
            rulesSeq,
            row.ruleVersion,
            row.sortedAt,
            row.tags,
            row.contentPrints,
        )
    }
}

/**
 * [values] and [search] are null for a message that was not sorted again: what is stored for it stays. Their
 * row numbers are 0 until the row is written. [namesMissed]: contacts could not be read for its names.
 */
class SortedMessage(
    val facts: SortedFacts,
    val values: List<ExtractedValueRow>?,
    val search: SearchRow?,
    val namesMissed: Boolean = false,
) {
    override fun toString() = "SortedMessage(content hidden)"
}

/**
 * The facts to write. A row that was not sorted again here, but was by another writer meanwhile, keeps what
 * that one found.
 */
internal fun SortedMessage.factsOver(
    before: MessageRow?,
    old: MessageRow?,
): SortedFacts {
    val kept = values == null && search == null
    val sortedSince =
        old != null && before != null && old.exactPrint == facts.exactPrint && old.sortedAt != before.sortedAt
    return if (kept && sortedSince) SortedFacts.of(checkNotNull(old), old.wordRuleIds, old.rulesSeq) else facts
}
