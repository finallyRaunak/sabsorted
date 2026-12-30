package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query

/** Sends, their parts, drafts and the SIM of a chat. Every change of a state names the state it expects. */
@Dao
@Suppress("TooManyFunctions") // One for each thing done with these tables.
interface SendDao {
    @Query("SELECT * FROM send WHERE id = :id")
    suspend fun send(id: Long): SendRow?

    @Query("SELECT * FROM send WHERE operation_id = :operationId ORDER BY recipient")
    suspend fun sendsOf(operationId: Long): List<SendRow>

    /** What a start has to look at: every send of [open], and of [failed] those that have no row. */
    @Query("SELECT * FROM send WHERE state IN (:open) OR (state IN (:failed) AND provider_id IS NULL)")
    suspend fun unsettled(
        open: List<SendState>,
        failed: List<SendState>,
    ): List<SendRow>

    /** The sends that name the row [providerId] of a message dated [dateMs]. The id alone can be used again. */
    @Query("SELECT * FROM send WHERE provider_id = :providerId AND message_date_ms = :dateMs")
    suspend fun sendsAt(
        providerId: Long,
        dateMs: Long,
    ): List<SendRow>

    @Insert
    suspend fun insertOperation(row: OperationRow)

    @Insert
    suspend fun insertSend(row: SendRow)

    @Insert
    suspend fun insertParts(rows: List<SendPartRow>)

    @Query("UPDATE send SET state = :to WHERE id = :id AND state = :from")
    suspend fun move(
        id: Long,
        from: SendState,
        to: SendState,
    ): Int

    @Query("UPDATE send SET provider_id = :providerId WHERE id = :id")
    suspend fun setRow(
        id: Long,
        providerId: Long,
    ): Int

    @Query("UPDATE send SET undo_until = :until, boot_count = :bootCount WHERE operation_id = :operationId")
    suspend fun setUndo(
        operationId: Long,
        until: Long,
        bootCount: Int,
    ): Int

    @Query(
        "UPDATE send SET state = 'SENDING', attempt = :attempt, part_count = :partCount, handed_at = :handedAt, " +
            "handed_elapsed = :handedElapsed, boot_count = :bootCount, sim_slot = :simSlot, " +
            "sim_sub_id = :simSubId WHERE id = :id AND state = :from",
    )
    @Suppress("LongParameterList") // One value for each column.
    suspend fun toSending(
        id: Long,
        from: SendState,
        attempt: Int,
        partCount: Int,
        handedAt: Long,
        handedElapsed: Long,
        bootCount: Int,
        simSlot: Int,
        simSubId: Int,
    ): Int

    @Query("SELECT * FROM send_part WHERE send_id = :sendId ORDER BY attempt, part_index")
    suspend fun parts(sendId: Long): List<SendPartRow>

    @Query("DELETE FROM send_part WHERE send_id = :sendId AND attempt = :attempt")
    suspend fun deleteParts(
        sendId: Long,
        attempt: Int,
    )

    @Query("DELETE FROM send_part WHERE send_id = :sendId")
    suspend fun deleteAllParts(sendId: Long)

    @Query("DELETE FROM send WHERE id = :id")
    suspend fun deleteSend(id: Long)

    @Query("DELETE FROM operation WHERE id = :id AND NOT EXISTS (SELECT 1 FROM send WHERE operation_id = :id)")
    suspend fun deleteOperationWithoutSends(id: Long)

    @Query("SELECT * FROM draft WHERE chat_key = :chatKey")
    suspend fun draft(chatKey: String): DraftRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDraft(row: DraftRow)

    @Query("DELETE FROM draft WHERE chat_key = :chatKey")
    suspend fun deleteDraft(chatKey: String)
}
