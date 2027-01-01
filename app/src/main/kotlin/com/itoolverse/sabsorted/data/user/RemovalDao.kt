package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.itoolverse.sabsorted.data.model.MessageKind

// A "Delete forever" that is not over.
private const val UNFINISHED = "type = 'DELETE_FOREVER' AND state NOT IN ('DONE', 'FAILED')"

// Notes that automatic removal may take: in the bin long enough, at a message, and in no unfinished work.
private const val DUE =
    "bin_at IS NOT NULL AND bin_at <= :latest AND provider_id IS NOT NULL AND id NOT IN " +
        "(SELECT item.decision_id FROM delete_item AS item JOIN operation AS work ON work.id = item.operation_id " +
        "WHERE item.done = 0 AND work.type = 'DELETE_FOREVER' AND work.state NOT IN ('DONE', 'FAILED'))"

/** What is asked of user.db for removals. */
@Dao
@Suppress("TooManyFunctions") // One query per step of a removal.
abstract class RemovalDao {
    @Query("SELECT * FROM delete_item")
    abstract suspend fun all(): List<DeleteItemRow>

    /** Whether the message at this id is an item, not done yet, of a "Delete forever" that is not over. */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM delete_item AS item " +
            "JOIN operation AS work ON work.id = item.operation_id " +
            "WHERE work.type = 'DELETE_FOREVER' AND work.state NOT IN ('DONE', 'FAILED') " +
            "AND item.done = 0 AND item.kind = :kind AND item.provider_id = :providerId)",
    )
    abstract suspend fun isBeingDeleted(
        kind: MessageKind,
        providerId: Long,
    ): Boolean

    /** The exact prints of the items at this id that are not done, of a "Delete forever" that is not over. */
    @Query(
        "SELECT item.exact_print FROM delete_item AS item JOIN operation AS work ON work.id = item.operation_id " +
            "WHERE work.type = 'DELETE_FOREVER' AND work.state NOT IN ('DONE', 'FAILED') " +
            "AND item.done = 0 AND item.kind = :kind AND item.provider_id = :providerId",
    )
    abstract suspend fun openPrints(
        kind: MessageKind,
        providerId: Long,
    ): List<String>

    @Query("SELECT EXISTS (SELECT 1 FROM message_decision WHERE " + DUE + ")")
    abstract suspend fun hasDue(latest: Long): Boolean

    /** An automatic item for each note that is due, in one statement. How many. */
    @Query(
        "INSERT INTO delete_item (operation_id, decision_id, kind, provider_id, exact_print, automatic, bin_at, " +
            "started, done) SELECT :operationId, id, kind, provider_id, exact_print, 1, bin_at, 0, 0 " +
            "FROM message_decision WHERE " + DUE,
    )
    abstract suspend fun addDue(
        operationId: Long,
        latest: Long,
    )

    @Insert
    abstract suspend fun insertWork(work: OperationRow)

    @Insert
    abstract suspend fun insertItems(items: List<DeleteItemRow>)

    /** Oldest first. */
    @Query("SELECT * FROM operation WHERE " + UNFINISHED + " ORDER BY created_at, id")
    abstract suspend fun unfinished(): List<OperationRow>

    /** 0 when someone else changed it first (DATA-35). */
    @Query(
        "UPDATE operation SET state = :to, owner = :owner, updated_at = :now, error_code = :error " +
            "WHERE id = :id AND state = :from AND owner IS :fromOwner",
    )
    @Suppress("LongParameterList") // The state and owner there were, and those to be.
    abstract suspend fun change(
        id: Long,
        from: OperationState,
        fromOwner: String?,
        to: OperationState,
        owner: String?,
        now: Long,
        error: String?,
    ): Int

    /** Items not done, a page after [afterId], which starts at Long.MIN_VALUE. */
    @Query(
        "SELECT * FROM delete_item WHERE operation_id = :operationId AND done = 0 AND decision_id > :afterId " +
            "ORDER BY decision_id LIMIT :limit",
    )
    abstract suspend fun open(
        operationId: Long,
        afterId: Long,
        limit: Int,
    ): List<DeleteItemRow>

    @Query("UPDATE delete_item SET started = 1 WHERE operation_id = :operationId AND decision_id = :decisionId")
    abstract suspend fun start(
        operationId: Long,
        decisionId: Long,
    )

    @Query("UPDATE delete_item SET done = 1 WHERE operation_id = :operationId AND decision_id = :decisionId")
    abstract suspend fun finish(
        operationId: Long,
        decisionId: Long,
    )

    @Query("DELETE FROM delete_item WHERE operation_id = :operationId")
    abstract suspend fun deleteItems(operationId: Long)

    /** Work that is over leaves nothing to keep. */
    @Query("DELETE FROM operation WHERE type = 'DELETE_FOREVER' AND state IN ('DONE', 'FAILED')")
    abstract suspend fun deleteFinished()

    /** The note of a removed message. Only with this print: a note that was written over since stays. */
    @Query("DELETE FROM message_decision WHERE id = :id AND exact_print = :exactPrint")
    abstract suspend fun deleteNote(
        id: Long,
        exactPrint: String,
    )

    /** Notes binned between a step back of the clock and [now] count their days from [now]. How many. */
    @Query(
        "UPDATE message_decision SET bin_at = :now, change_seq = :seq WHERE bin_at >= :steppedTo AND bin_at < :now",
    )
    abstract suspend fun correctBinTimes(
        steppedTo: Long,
        now: Long,
        seq: Long,
    ): Int
}
