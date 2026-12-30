// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The decision tables of user.db: what only the person can make again. Never dropped, only migrated.

package com.itoolverse.sabsorted.data.user

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.parser.Category

/** A note on one message. [providerId] is null while the message it belongs to is not found (DATA-10). */
@Entity(
    tableName = "message_decision",
    indices = [
        Index("kind", "provider_id", unique = true),
        Index("fingerprint"),
        Index("bin_at"),
        Index("starred_at"),
        Index("archived_at"),
        Index("change_seq"),
    ],
)
@Suppress("LongParameterList") // One value for each column.
data class MessageDecisionRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: MessageKind,
    @ColumnInfo(name = "provider_id") val providerId: Long?,
    val fingerprint: String,
    @ColumnInfo(name = "exact_print") val exactPrint: String,
    val recipe: Int,
    @ColumnInfo(name = "date_ms") val dateMs: Long,
    @ColumnInfo(name = "starred_at") val starredAt: Long? = null,
    @ColumnInfo(name = "archived_at") val archivedAt: Long? = null,
    @ColumnInfo(name = "bin_at") val binAt: Long? = null,
    @ColumnInfo(name = "identical_count") val identicalCount: Int? = null,
    @ColumnInfo(name = "corrected_category") val correctedCategory: Category? = null,
    val country: String? = null,
    @ColumnInfo(name = "not_spam_at") val notSpamAt: Long? = null,
    @ColumnInfo(name = "marked_spam_at") val markedSpamAt: Long? = null,
    @ColumnInfo(name = "decided_at") val decidedAt: Long? = null,
    /** The change number of the person's latest act on this note, which orders the notes that wait. */
    @ColumnInfo(name = "decided_seq") val decidedSeq: Long? = null,
    @ColumnInfo(name = "kept_at") val keptAt: Long? = null,
    @ColumnInfo(name = "unmatched_since") val unmatchedSince: Long? = null,
    @ColumnInfo(name = "change_seq") val changeSeq: Long,
) {
    /** Whether it records more than a country: something the person chose, or that was kept for them. */
    val holdsDecision: Boolean
        get() =
            listOf(starredAt, archivedAt, binAt, correctedCategory, notSpamAt, markedSpamAt, decidedAt, keptAt)
                .any { it != null }

    // A print could be tried against every possible code, so it is not shown.
    override fun toString() = "MessageDecisionRow($id)"
}

@Entity(tableName = "chat_decision", indices = [Index("change_seq")])
class ChatDecisionRow(
    @PrimaryKey @ColumnInfo(name = "chat_key") val chatKey: String,
    @ColumnInfo(name = "pinned_at") val pinnedAt: Long?,
    @ColumnInfo(name = "muted_at") val mutedAt: Long?,
    @ColumnInfo(name = "change_seq") val changeSeq: Long,
)

enum class SenderList { BLOCKED, TRUSTED, MUTED, NOT_SPAM }

@Entity(tableName = "sender_rule", primaryKeys = ["sender_key", "list"], indices = [Index("change_seq")])
class SenderRuleRow(
    @ColumnInfo(name = "sender_key") val senderKey: String,
    val list: SenderList,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "removed_at") val removedAt: Long?,
    @ColumnInfo(name = "change_seq") val changeSeq: Long,
)

@Entity(
    tableName = "sender_correction",
    primaryKeys = ["sender_key", "created_at"],
    indices = [Index("change_seq")],
)
class SenderCorrectionRow(
    @ColumnInfo(name = "sender_key") val senderKey: String,
    val category: Category,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "removed_at") val removedAt: Long?,
    @ColumnInfo(name = "change_seq") val changeSeq: Long,
)

enum class SpamRuleType { SENDER, WORDS }

/** [value] is a sender key, or the words of a rule with a line break between them. */
@Entity(
    tableName = "spam_rule",
    indices = [Index("rule_type", "value", unique = true), Index("change_seq")],
)
class SpamRuleRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "rule_type") val ruleType: SpamRuleType,
    val value: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "removed_at") val removedAt: Long?,
    @ColumnInfo(name = "change_seq") val changeSeq: Long,
) {
    override fun toString() = "SpamRuleRow($id)"
}

/** One row, [id] always 1. [lastChange] is the number the newest decision took. */
@Entity(tableName = "db_info")
data class DbInfoRow(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "generation_id") val generationId: String,
    @ColumnInfo(name = "last_change") val lastChange: Long,
    @ColumnInfo(name = "imported_at") val importedAt: Long?,
    @ColumnInfo(name = "derived_lost_at") val derivedLostAt: Long?,
)
