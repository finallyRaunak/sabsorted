// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.user

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import com.itoolverse.sabsorted.data.model.MessageKind
import kotlinx.coroutines.flow.Flow

/** A message that a note names. */
class NotedMessage(
    val kind: MessageKind,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "date_ms") val dateMs: Long,
)

/**
 * No function deletes a decision. Lists of ids, keys and prints are of at most one page. The reads of rules
 * return removed ones too, as a removed correction still holds for the messages it was in force for.
 *
 * An upsert replaces the row with the same key, which is each such table's only unique column set. Room's own
 * upsert is not used: it reads the error message, which unit tests do not get.
 */
@Dao
@Suppress("TooManyFunctions") // One for each thing done with user.db.
abstract class UserDao {
    @Query("SELECT * FROM db_info WHERE id = 1")
    abstract suspend fun info(): DbInfoRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putInfo(info: DbInfoRow)

    /** The row, made with [generationId] when there is none. */
    @Transaction
    open suspend fun ensureInfo(generationId: String): DbInfoRow =
        info() ?: DbInfoRow(generationId = generationId, lastChange = 0, importedAt = null, derivedLostAt = null)
            .also { putInfo(it) }

    /** Only when derived.db was filled before: it sets nothing while `imported_at` is empty. */
    @Query("UPDATE db_info SET derived_lost_at = :at WHERE imported_at IS NOT NULL")
    abstract suspend fun markDerivedLost(at: Long): Int

    @Query("SELECT * FROM message_decision WHERE kind = :kind AND provider_id IN (:ids) ORDER BY id")
    abstract suspend fun notesAt(
        kind: MessageKind,
        ids: List<Long>,
    ): List<MessageDecisionRow>

    @Query("SELECT * FROM message_decision WHERE id IN (:ids) ORDER BY id")
    abstract suspend fun notesById(ids: List<Long>): List<MessageDecisionRow>

    @Query("SELECT * FROM message_decision WHERE fingerprint IN (:prints) ORDER BY id")
    abstract suspend fun notesByFingerprint(prints: List<String>): List<MessageDecisionRow>

    /** Notes whose message is not found, a page after [afterId], which starts at 0. */
    @Query("SELECT * FROM message_decision WHERE provider_id IS NULL AND id > :afterId ORDER BY id LIMIT :limit")
    abstract suspend fun unmatchedNotes(
        afterId: Long,
        limit: Int,
    ): List<MessageDecisionRow>

    /** Notes that name a message, by its id, a page after [providerId]. */
    @Query(
        "SELECT * FROM message_decision WHERE kind = :kind AND provider_id > :providerId " +
            "ORDER BY provider_id LIMIT :limit",
    )
    abstract suspend fun linkedNotes(
        kind: MessageKind,
        providerId: Long,
        limit: Int,
    ): List<MessageDecisionRow>

    /** Changes when an archive mark is made. Null without any. */
    @Query("SELECT MAX(change_seq) FROM message_decision WHERE archived_at IS NOT NULL")
    abstract suspend fun latestArchiveChange(): Long?

    /** Notes with an archive mark, a page after [afterId], which starts at 0. */
    @Query("SELECT * FROM message_decision WHERE archived_at IS NOT NULL AND id > :afterId ORDER BY id LIMIT :limit")
    abstract suspend fun archivedNotes(
        afterId: Long,
        limit: Int,
    ): List<MessageDecisionRow>

    /** Every message a note has in the recycle bin. */
    @Query(
        "SELECT kind, provider_id, date_ms FROM message_decision " +
            "WHERE bin_at IS NOT NULL AND provider_id IS NOT NULL",
    )
    abstract suspend fun binned(): List<NotedMessage>

    /** Every message a note has starred. */
    @Query(
        "SELECT kind, provider_id, date_ms FROM message_decision " +
            "WHERE starred_at IS NOT NULL AND provider_id IS NOT NULL",
    )
    abstract suspend fun starred(): List<NotedMessage>

    /** Returns the note's number. Fails when another note names the same message. */
    @Insert
    abstract suspend fun insertNote(note: MessageDecisionRow): Long

    @Update
    abstract suspend fun updateNote(note: MessageDecisionRow): Int

    @Query("SELECT * FROM message_decision WHERE change_seq = :seq AND id > :afterId ORDER BY id LIMIT :limit")
    abstract suspend fun notesChangedAt(
        seq: Long,
        afterId: Long,
        limit: Int,
    ): List<MessageDecisionRow>

    @Query("SELECT * FROM chat_decision WHERE change_seq = :seq")
    abstract suspend fun chatsChangedAt(seq: Long): List<ChatDecisionRow>

    @Query("SELECT * FROM sender_rule WHERE change_seq = :seq")
    abstract suspend fun sendersChangedAt(seq: Long): List<SenderRuleRow>

    @Query("SELECT * FROM sender_correction WHERE change_seq = :seq")
    abstract suspend fun correctionsChangedAt(seq: Long): List<SenderCorrectionRow>

    @Query("SELECT * FROM spam_rule WHERE change_seq = :seq")
    abstract suspend fun spamRulesChangedAt(seq: Long): List<SpamRuleRow>

    /** The lowest change number above [seq] that a row of any table holds, or null. */
    @Query(
        "SELECT MIN(next) FROM (" +
            "SELECT MIN(change_seq) AS next FROM message_decision WHERE change_seq > :seq " +
            "UNION ALL SELECT MIN(change_seq) FROM chat_decision WHERE change_seq > :seq " +
            "UNION ALL SELECT MIN(change_seq) FROM sender_rule WHERE change_seq > :seq " +
            "UNION ALL SELECT MIN(change_seq) FROM sender_correction WHERE change_seq > :seq " +
            "UNION ALL SELECT MIN(change_seq) FROM spam_rule WHERE change_seq > :seq)",
    )
    abstract suspend fun nextChangeAfter(seq: Long): Long?

    @Query("SELECT * FROM sender_rule")
    abstract suspend fun senderRules(): List<SenderRuleRow>

    @Query("SELECT * FROM sender_correction ORDER BY sender_key, created_at")
    abstract suspend fun corrections(): List<SenderCorrectionRow>

    @Query("SELECT * FROM spam_rule ORDER BY id")
    abstract suspend fun spamRules(): List<SpamRuleRow>

    @Query("SELECT * FROM chat_decision WHERE chat_key IN (:keys)")
    abstract suspend fun chatDecisions(keys: List<String>): List<ChatDecisionRow>

    /** Also of chats that have no message now. */
    @Query("SELECT * FROM chat_decision")
    abstract suspend fun allChatDecisions(): List<ChatDecisionRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertChatDecision(row: ChatDecisionRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertSenderRule(row: SenderRuleRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertCorrection(row: SenderCorrectionRow)

    /**
     * Writes [row] over the rule with its number, or over the one with its type and value, or adds it. Returns
     * the rule's number. A plain upsert would write nothing for a rule that is added again without a number.
     */
    @Transaction
    open suspend fun upsertSpamRule(row: SpamRuleRow): Long {
        val id = if (row.id != 0L) row.id else spamRuleId(row.ruleType, row.value) ?: return insertSpamRule(row)
        val saved = SpamRuleRow(id, row.ruleType, row.value, row.createdAt, row.removedAt, row.changeSeq)
        return if (updateSpamRule(saved) == 1) id else insertSpamRule(saved)
    }

    @Query("SELECT id FROM spam_rule WHERE rule_type = :type AND value = :value")
    protected abstract suspend fun spamRuleId(
        type: SpamRuleType,
        value: String,
    ): Long?

    @Insert
    protected abstract suspend fun insertSpamRule(row: SpamRuleRow): Long

    @Update
    protected abstract suspend fun updateSpamRule(row: SpamRuleRow): Int

    /** The sender keys on [list] now, newest first. */
    @Query("SELECT sender_key FROM sender_rule WHERE list = :list AND removed_at IS NULL ORDER BY created_at DESC")
    abstract fun observeList(list: SenderList): Flow<List<String>>

    /** The spam rules in force now, newest first. */
    @Query("SELECT * FROM spam_rule WHERE removed_at IS NULL ORDER BY created_at DESC, id DESC")
    abstract fun observeSpamRules(): Flow<List<SpamRuleRow>>
}
