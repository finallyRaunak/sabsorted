package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Update
import com.itoolverse.sabsorted.data.model.MessageKind
import kotlinx.coroutines.flow.Flow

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

    /**
     * The sends that may be of one message: those that name its row, those of its print that have none recorded,
     * and every picture message with none recorded, as its print can differ from its row's.
     */
    @Query(
        "SELECT * FROM send WHERE kind = :kind AND " +
            "(provider_id = :providerId OR (provider_id IS NULL AND (exact_print = :exactPrint OR kind = 'MMS')))",
    )
    suspend fun sendsNaming(
        kind: MessageKind,
        providerId: Long,
        exactPrint: String,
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

    @Query("UPDATE send SET provider_id = NULL WHERE id = :id")
    suspend fun clearRow(id: Long): Int

    @Query("UPDATE send SET undo_until = :until, boot_count = :bootCount WHERE operation_id = :operationId")
    suspend fun setUndo(
        operationId: Long,
        until: Long,
        bootCount: Int,
    ): Int

    @Query(
        "UPDATE send SET state = 'SENDING', attempt = :attempt, part_count = :partCount, handed_at = :handedAt, " +
            "handed_elapsed = :handedElapsed, boot_count = :bootCount, sim_slot = :simSlot, " +
            "sim_sub_id = :simSubId, handed_uptime = :handedUptime, answered_elapsed = NULL " +
            "WHERE id = :id AND state = :from",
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
        handedUptime: Long?,
    ): Int

    /** The time of the first answer of a picture message's latest try, within the start it was handed over in. */
    @Query(
        "UPDATE send SET answered_elapsed = :elapsed WHERE id = :id AND kind = 'MMS' AND attempt = :attempt " +
            "AND boot_count = :bootCount AND answered_elapsed IS NULL",
    )
    suspend fun setAnswered(
        id: Long,
        attempt: Int,
        elapsed: Long,
        bootCount: Int,
    )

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

    @Query("SELECT * FROM draft WHERE chat_key = :chatKey")
    fun draftChanges(chatKey: String): Flow<DraftRow?>

    @Query("SELECT * FROM draft")
    suspend fun drafts(): List<DraftRow>

    /** The sends of messages dated [dateMs]. */
    @Query("SELECT * FROM send WHERE message_date_ms = :dateMs")
    suspend fun sendsDated(dateMs: Long): List<SendRow>

    @Query("SELECT * FROM chat_sim WHERE chat_key = :chatKey")
    suspend fun chatSim(chatKey: String): ChatSimRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putChatSim(row: ChatSimRow)

    @Query("SELECT * FROM send_part WHERE send_id = :sendId AND attempt = :attempt AND part_index = :partIndex")
    suspend fun part(
        sendId: Long,
        attempt: Int,
        partIndex: Int,
    ): SendPartRow?

    @Update
    suspend fun setPart(row: SendPartRow)

    @Query("SELECT * FROM send WHERE state = 'SENDING'")
    suspend fun sending(): List<SendRow>

    /**
     * The sends whose state may not yet say what was stored of them: those that wait or are in doubt, and those
     * with a part that was accepted or delivered beside a state that does not say so.
     */
    @Query(
        "SELECT id FROM send WHERE state IN ('SENDING', 'UNKNOWN') " +
            "OR (state = 'FAILED' AND EXISTS (SELECT 1 FROM send_part WHERE send_id = send.id " +
            "AND (sent_result = -1 OR delivery_result = 'DELIVERED'))) " +
            "OR (state = 'SENT' AND EXISTS (SELECT 1 FROM send_part WHERE send_id = send.id " +
            "AND delivery_result = 'DELIVERED')) " +
            // An unclear result of a picture message, beside a state that says it surely did not go.
            "OR (state = 'FAILED' AND EXISTS (SELECT 1 FROM send_part WHERE send_id = send.id " +
            "AND sent_result BETWEEN -3999 AND -3000))",
    )
    suspend fun unsettledResults(): List<Long>

    @Query("SELECT * FROM operation WHERE id = :id")
    suspend fun operation(id: Long): OperationRow?

    /** The sends' operations that are not over, or whose rows in Android's store are still to be moved. */
    @Query(
        "SELECT id FROM operation WHERE type = 'SEND' " +
            "AND (state IN ('WAITING', 'RUNNING') OR error_code IS NOT NULL)",
    )
    suspend fun openSendOperations(): List<Long>

    @Query("UPDATE operation SET state = :state, updated_at = :updatedAt WHERE id = :id")
    suspend fun setOperationState(
        id: Long,
        state: OperationState,
        updatedAt: Long,
    )

    @Query("UPDATE operation SET error_code = :errorCode WHERE id = :id")
    suspend fun setOperationError(
        id: Long,
        errorCode: String?,
    )

    /**
     * The picture messages with something left to do. A sent one has, while it has no row recorded or its
     * operation says that a row is still to be moved.
     */
    @Query(
        "SELECT * FROM send WHERE kind = 'MMS' AND (state NOT IN ('SENT', 'DELIVERED') OR provider_id IS NULL " +
            "OR operation_id IN (SELECT id FROM operation WHERE error_code IS NOT NULL))",
    )
    suspend fun openPictureSends(): List<SendRow>

    /** The state of every send of one picture message. */
    @Query("SELECT state FROM send WHERE transaction_id = :transactionId")
    suspend fun statesOf(transactionId: String): List<SendState>

    /** Those handed over since the start [bootCount] of the phone, in that order. */
    @Query(
        "SELECT * FROM send WHERE kind = 'MMS' AND boot_count = :bootCount AND handed_elapsed IS NOT NULL " +
            "ORDER BY handed_elapsed, id",
    )
    suspend fun picturesHandedIn(bootCount: Int): List<SendRow>

    /** The part that stands for the latest attempt of each of [picturesHandedIn]. */
    @Query(
        "SELECT p.* FROM send_part p JOIN send s ON s.id = p.send_id AND s.attempt = p.attempt " +
            "WHERE s.kind = 'MMS' AND s.boot_count = :bootCount AND p.part_index = 0",
    )
    suspend fun picturePartsOf(bootCount: Int): List<SendPartRow>

    /**
     * The picture messages asked of the server since the start [bootCount] that Android may still hold: those
     * with no answer, also where we gave up on one and wait to ask again.
     */
    @Query(
        "SELECT * FROM mms_download WHERE boot_count = :bootCount AND asked_elapsed IS NOT NULL " +
            "AND (state = 'MMS_DOWNLOADING' OR (state = 'MMS_WAITING' AND operation_id IN " +
            "(SELECT id FROM operation WHERE error_code IS NULL)))",
    )
    suspend fun downloadsAskedIn(bootCount: Int): List<DownloadRow>

    /** The files of every draft that has some. */
    @Query("SELECT attachment_files FROM draft WHERE attachment_files IS NOT NULL")
    suspend fun draftFiles(): List<String>
}
