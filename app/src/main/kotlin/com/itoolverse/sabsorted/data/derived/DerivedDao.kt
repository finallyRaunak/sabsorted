package com.itoolverse.sabsorted.data.derived

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason

/**
 * Lists of ids, keys and prints are of at most one page. A query with `afterRow` goes on from the last row
 * number of the page before, and starts at 0.
 */
@Dao
@Suppress("TooManyFunctions") // One for each thing done with derived.db.
abstract class DerivedDao {
    @Query("SELECT * FROM message WHERE kind = :kind AND provider_id IN (:ids) ORDER BY provider_id")
    abstract suspend fun rowsAt(
        kind: MessageKind,
        ids: List<Long>,
    ): List<MessageRow>

    /** At most [limit] from [firstId] on. The next page starts after the last number returned. */
    @Query(
        "SELECT * FROM message WHERE kind = :kind AND provider_id BETWEEN :firstId AND :lastId " +
            "ORDER BY provider_id LIMIT :limit",
    )
    abstract suspend fun rowsBetween(
        kind: MessageKind,
        firstId: Long,
        lastId: Long,
        limit: Int,
    ): List<MessageRow>

    @Query("SELECT * FROM message WHERE kind = :kind AND provider_id > :id ORDER BY provider_id LIMIT :limit")
    abstract suspend fun rowsAfterId(
        kind: MessageKind,
        id: Long,
        limit: Int,
    ): List<MessageRow>

    /** Every row with one of [prints]: the candidates for a note that lost its message. */
    @Query("SELECT * FROM message WHERE fingerprint IN (:prints) AND +kind = :kind ORDER BY provider_id")
    abstract suspend fun rowsWithFingerprint(
        kind: MessageKind,
        prints: List<String>,
    ): List<MessageRow>

    @Query("SELECT * FROM message WHERE sender_key = :key AND row_id > :afterRow ORDER BY row_id LIMIT :limit")
    abstract suspend fun rowsWithSender(
        key: String,
        afterRow: Long,
        limit: Int,
    ): List<MessageRow>

    @Query("SELECT * FROM message WHERE chat_key = :chatKey AND row_id > :afterRow ORDER BY row_id LIMIT :limit")
    abstract suspend fun rowsInChat(
        chatKey: String,
        afterRow: Long,
        limit: Int,
    ): List<MessageRow>

    /** The senders that have rows, a page after [after], which starts as an empty text. */
    @Query("SELECT DISTINCT sender_key FROM message WHERE sender_key > :after ORDER BY sender_key LIMIT :limit")
    abstract suspend fun senderKeysAfter(
        after: String,
        limit: Int,
    ): List<String>

    /** The chats that have rows, a page after [after], which starts as an empty text. */
    @Query("SELECT DISTINCT chat_key FROM message WHERE chat_key > :after ORDER BY chat_key LIMIT :limit")
    abstract suspend fun chatKeysAfter(
        after: String,
        limit: Int,
    ): List<String>

    /** Rows listed later than [latestMs] by their sending date go back to the date of arrival. */
    @Query("UPDATE message SET list_date_ms = date_ms WHERE list_date_ms > :latestMs AND list_date_ms != date_ms")
    abstract suspend fun healListDates(latestMs: Long): Int

    /** Rows that a word rule of the person catches. */
    @Query("SELECT * FROM message WHERE row_id > :afterRow AND word_rule_ids != '' ORDER BY row_id LIMIT :limit")
    abstract suspend fun rowsWithWordRules(
        afterRow: Long,
        limit: Int,
    ): List<MessageRow>

    @Query("SELECT * FROM message WHERE row_id > :afterRow ORDER BY row_id LIMIT :limit")
    abstract suspend fun allRows(
        afterRow: Long,
        limit: Int,
    ): List<MessageRow>

    @Query(
        "UPDATE message SET category = :category, reason = :reason, placement = :placement, " +
            "warnings = :warnings WHERE row_id = :rowId",
    )
    abstract suspend fun updatePlacement(
        rowId: Long,
        category: Category?,
        reason: Reason?,
        placement: MessagePlace,
        warnings: String,
    ): Int

    /**
     * For a merge of rules under [number]: every row in one of [places] stays where it is, whatever rule of
     * that change or an earlier one says.
     */
    @Query(
        "UPDATE message SET held_seq = MAX(held_seq, :number), rules_seq = MAX(rules_seq, :number) " +
            "WHERE placement IN (:places)",
    )
    abstract suspend fun holdAll(
        places: List<MessagePlace>,
        number: Long,
    ): Int

    @Query("UPDATE message SET held_seq = :heldSeq WHERE row_id = :rowId")
    abstract suspend fun updateHeld(
        rowId: Long,
        heldSeq: Long,
    ): Int

    /** The exact print and the chat of a message hang on which numbers are this phone's. */
    @Query("UPDATE message SET chat_key = :chatKey WHERE row_id = :rowId")
    abstract suspend fun updateChatKey(
        rowId: Long,
        chatKey: String,
    ): Int

    /** What can change in Android's store without the message becoming another one. */
    @Query("UPDATE message SET box = :box, is_read = :isRead WHERE row_id = :rowId")
    abstract suspend fun updateState(
        rowId: Long,
        box: MessageBox,
        isRead: Boolean,
    ): Int

    /** Android can give the messages of a chat another thread. */
    @Query("UPDATE message SET thread_id = :threadId WHERE row_id = :rowId")
    abstract suspend fun updateThread(
        rowId: Long,
        threadId: Long,
    ): Int

    /**
     * Makes the rows of these senders and chats stale, so that they are sorted again. The call is counted, so
     * that a write that is under way hears of it, also for a row that was stale already or is not there yet.
     */
    @Transaction
    open suspend fun markStale(
        senderKeys: List<String>,
        chatKeys: List<String> = emptyList(),
    ): Int {
        val marked = clearRuleVersions(senderKeys) + clearChatRuleVersions(chatKeys)
        putState(SyncKey.STALE_MARKS, (staleMarks() + 1).toString())
        return marked
    }

    @Query("UPDATE message SET rule_version = 0 WHERE sender_key IN (:senderKeys)")
    protected abstract suspend fun clearRuleVersions(senderKeys: List<String>): Int

    @Query("UPDATE message SET rule_version = 0 WHERE chat_key IN (:chatKeys)")
    protected abstract suspend fun clearChatRuleVersions(chatKeys: List<String>): Int

    suspend fun staleMarks(): Long = state(SyncKey.STALE_MARKS)?.toLongOrNull() ?: 0

    /** For a user.db that is new or was replaced: its numbers and word rule ids mean nothing here. */
    @Transaction
    open suspend fun resetGeneration() {
        clearRuleMarks()
        putState(SyncKey.APPLIED_CHANGE, "0")
    }

    @Query("UPDATE message SET rules_seq = 0, held_seq = 0, word_rule_ids = ''")
    protected abstract suspend fun clearRuleMarks()

    /** Returns the row number. Fails when the message already has a row. */
    @Insert
    abstract suspend fun insertRow(row: MessageRow): Long

    @Update
    abstract suspend fun updateRow(row: MessageRow): Int

    /** A row never goes without its values and its words in the index. */
    @Transaction
    open suspend fun deleteRows(rowIds: List<Long>) {
        deleteValues(rowIds)
        deleteSearch(rowIds)
        deleteMessages(rowIds)
    }

    @Query("DELETE FROM message WHERE row_id IN (:rowIds)")
    protected abstract suspend fun deleteMessages(rowIds: List<Long>)

    /** Adds or replaces by row, name and position. To drop values that are gone, delete first. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putValues(values: List<ExtractedValueRow>)

    @Query("SELECT * FROM extracted_value WHERE row_id IN (:rowIds) ORDER BY row_id, name, position")
    abstract suspend fun values(rowIds: List<Long>): List<ExtractedValueRow>

    @Query("DELETE FROM extracted_value WHERE row_id IN (:rowIds)")
    abstract suspend fun deleteValues(rowIds: List<Long>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun putSearch(rows: List<SearchRow>)

    @Query("DELETE FROM search_index WHERE rowid IN (:rowIds)")
    abstract suspend fun deleteSearch(rowIds: List<Long>)

    /**
     * Rows sorted by rules older than [version], or before the word rule of [rulesSeq], newest first. To go on
     * past rows that could not be sorted, pass the date and row number of the last one.
     */
    @Query(
        "SELECT * FROM message WHERE row_id IN (" +
            "SELECT row_id FROM message WHERE rule_version < :version " +
            "UNION SELECT row_id FROM message WHERE rules_seq < :rulesSeq) " +
            "AND (list_date_ms < :beforeDateMs OR (list_date_ms = :beforeDateMs AND row_id < :beforeRow)) " +
            "ORDER BY list_date_ms DESC, row_id DESC LIMIT :limit",
    )
    abstract suspend fun staleRows(
        version: Int,
        rulesSeq: Long,
        limit: Int,
        beforeDateMs: Long = Long.MAX_VALUE,
        beforeRow: Long = Long.MAX_VALUE,
    ): List<MessageRow>

    @Query("SELECT value FROM sync_state WHERE `key` = :key")
    abstract suspend fun state(key: SyncKey): String?

    @Query("INSERT OR REPLACE INTO sync_state (`key`, value) VALUES (:key, :value)")
    abstract suspend fun putState(
        key: SyncKey,
        value: String,
    )

    @Query(
        "INSERT OR REPLACE INTO sync_state (`key`, value) SELECT 'CONTACTS_MISSED', " +
            "1 + IFNULL((SELECT value FROM sync_state WHERE `key` = 'CONTACTS_MISSED'), 0)",
    )
    abstract suspend fun countContactsMissed()

    @Query("DELETE FROM sync_state WHERE `key` = 'CONTACTS_MISSED'")
    abstract suspend fun contactsFound()

    /**
     * Takes every contact's name out, with no message read or sorted. The index is due to be cleaned, also when
     * nothing is left to clear: a name changed earlier can still be in it. The change is counted as in
     * [markStale], so that names read before are not used again. Done once. The marker keeps whether there was
     * anything to forget.
     */
    @Transaction
    open suspend fun forgetContacts() {
        if (state(SyncKey.NAMES_FORGOTTEN) != null) return
        val forgotten = clearNames() + deleteContacts()
        putState(SyncKey.INDEX_CLEANUP_DUE, true.toString())
        putState(SyncKey.STALE_MARKS, (staleMarks() + 1).toString())
        putState(SyncKey.NAMES_FORGOTTEN, (forgotten > 0).toString())
    }

    /**
     * Contacts can be read again. Who counted as a contact when a row was sorted is not kept, and one deleted
     * meanwhile is in no list to compare with: where something was forgotten, every row is to be sorted again.
     * In one transaction, so that it is done once and is not lost by a death.
     */
    @Transaction
    open suspend fun namesAllowed() {
        if (state(SyncKey.NAMES_FORGOTTEN) == true.toString()) {
            clearAllRuleVersions()
            putState(SyncKey.STALE_MARKS, (staleMarks() + 1).toString())
        }
        clearNamesForgotten()
    }

    @Query("UPDATE message SET rule_version = 0")
    protected abstract suspend fun clearAllRuleVersions()

    @Query("DELETE FROM sync_state WHERE `key` = 'NAMES_FORGOTTEN'")
    protected abstract suspend fun clearNamesForgotten()

    /** The index is due to be cleaned when the row at [rowId] holds a contact's name other than [name]. */
    @Query(
        "INSERT OR REPLACE INTO sync_state (`key`, value) SELECT 'INDEX_CLEANUP_DUE', 'true' " +
            "FROM search_index WHERE rowid = :rowId AND name != '' AND name != :name",
    )
    abstract suspend fun cleanupDueIfNameGoes(
        rowId: Long,
        name: String,
    )

    @Query("UPDATE search_index SET name = '' WHERE name != ''")
    protected abstract suspend fun clearNames(): Int

    @Query("SELECT * FROM known_contact ORDER BY sender_key, name")
    abstract suspend fun knownContacts(): List<KnownContactRow>

    @Transaction
    open suspend fun replaceContacts(contacts: List<KnownContactRow>) {
        deleteContacts()
        insertContacts(contacts)
    }

    @Query("DELETE FROM known_contact")
    protected abstract suspend fun deleteContacts(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertContacts(contacts: List<KnownContactRow>)

    /**
     * Unread rows of [inbox] protected as a code and not yet `code_alerted`: listed since [sinceMs], or above
     * the id given for their kind, whatever their date.
     */
    @Query(
        "SELECT * FROM message WHERE code_protected = 1 AND code_alerted = 0 AND is_read = 0 AND box = :inbox " +
            "AND (list_date_ms >= :sinceMs OR (kind = :sms AND provider_id > :aboveSms) " +
            "OR (kind = :mms AND provider_id > :aboveMms)) ORDER BY list_date_ms",
    )
    @Suppress("LongParameterList") // The last three only name the constants of the query.
    abstract suspend fun unalertedCodes(
        sinceMs: Long,
        aboveSms: Long,
        aboveMms: Long,
        inbox: MessageBox = MessageBox.INBOX,
        sms: MessageKind = MessageKind.SMS,
        mms: MessageKind = MessageKind.MMS,
    ): List<MessageRow>

    @Query("UPDATE message SET code_alerted = 1 WHERE kind = :kind AND provider_id = :id AND date_ms = :dateMs")
    abstract suspend fun setCodeAlerted(
        kind: MessageKind,
        id: Long,
        dateMs: Long,
    ): Int

    @Query("SELECT COUNT(*) FROM message")
    abstract suspend fun count(): Int
}
