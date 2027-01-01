package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.itoolverse.sabsorted.data.model.MessageKind

/** What is asked of user.db for restores. Every change of a state names the state and owner it expects. */
@Dao
@Suppress("TooManyFunctions") // One for each thing done with a restore.
abstract class RestoreDao {
    @Query("SELECT * FROM restore_state")
    abstract suspend fun all(): List<RestoreStateRow>

    @Query("SELECT * FROM restore_state WHERE operation_id = :id")
    abstract suspend fun state(id: Long): RestoreStateRow?

    /** Those not over, the newest last. */
    @Query(
        "SELECT * FROM operation WHERE type = 'RESTORE' AND state IN ('RUNNING', 'PAUSED') " +
            "ORDER BY created_at, id",
    )
    abstract suspend fun unfinished(): List<OperationRow>

    /** How often the whole of the file with [headerHash] has been restored, its choices too. */
    @Query(
        "SELECT COUNT(*) FROM restore_state r JOIN operation o ON o.id = r.operation_id " +
            "WHERE r.header_hash = :headerHash AND r.messages_only = 0 AND o.state = 'DONE'",
    )
    abstract suspend fun timesDone(headerHash: String): Int

    @Insert
    abstract suspend fun insertOperation(row: OperationRow)

    @Insert
    abstract suspend fun insertState(row: RestoreStateRow)

    /** Takes a restore over, from this process or from one that ended. */
    @Query(
        "UPDATE operation SET state = 'RUNNING', owner = :owner, error_code = NULL, updated_at = :now " +
            "WHERE id = :id AND state = :from",
    )
    abstract suspend fun claim(
        id: Long,
        from: OperationState,
        owner: String,
        now: Long,
    ): Int

    @Query(
        "UPDATE operation SET state = :to, error_code = :errorCode, updated_at = :now " +
            "WHERE id = :id AND state = 'RUNNING' AND owner = :owner",
    )
    abstract suspend fun leaveRunning(
        id: Long,
        owner: String,
        to: OperationState,
        errorCode: String?,
        now: Long,
    ): Int

    /** Ends one that another restore takes the place of. */
    @Query(
        "UPDATE operation SET state = 'FAILED', error_code = :errorCode, updated_at = :now " +
            "WHERE id = :id AND state = :from",
    )
    abstract suspend fun end(
        id: Long,
        from: OperationState,
        errorCode: String,
        now: Long,
    ): Int

    @Query("UPDATE restore_state SET wrapped_key = :key WHERE operation_id = :id")
    abstract suspend fun setKey(
        id: Long,
        key: ByteArray?,
    )

    @Query("UPDATE restore_state SET blocked_senders = blocked_senders + :count WHERE operation_id = :id")
    abstract suspend fun addBlocked(
        id: Long,
        count: Int,
    )

    /** The chat of the send record made for a message this restore added. */
    @Query(
        "UPDATE send SET chat_key = :chatKey " +
            "WHERE kind = :kind AND provider_id = :providerId AND exact_print = :exactPrint",
    )
    abstract suspend fun setSendChat(
        kind: MessageKind,
        providerId: Long,
        exactPrint: String,
        chatKey: String,
    )

    @Query("UPDATE restore_state SET writing_record = :record, writing_tr_id = :trId WHERE operation_id = :id")
    abstract suspend fun setWriting(
        id: Long,
        record: Int?,
        trId: String?,
    )

    @Query("UPDATE restore_state SET added = added + :count WHERE operation_id = :id")
    abstract suspend fun addAdded(
        id: Long,
        count: Int,
    )

    @Query("UPDATE restore_state SET skipped = :count WHERE operation_id = :id")
    abstract suspend fun setSkipped(
        id: Long,
        count: Int,
    )

    @Query("UPDATE restore_state SET added = :count WHERE operation_id = :id")
    abstract suspend fun setAdded(
        id: Long,
        count: Int,
    )

    /** Kept as first counted: a later run finds what an earlier one added on the phone too. */
    @Query("UPDATE restore_state SET already_here = :count WHERE operation_id = :id AND already_here IS NULL")
    abstract suspend fun setAlreadyHere(
        id: Long,
        count: Int,
    )
}
