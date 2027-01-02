package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import com.itoolverse.sabsorted.data.model.MessageKind
import kotlinx.coroutines.flow.Flow

/** What is asked of user.db for backups. */
@Dao
@Suppress("TooManyFunctions") // One for each thing asked.
abstract class BackupDao {
    /** Oldest first, by the running number: a date says nothing once the clock has been wrong. */
    @Query("SELECT * FROM backup_file ORDER BY seq")
    abstract suspend fun all(): List<BackupFileRow>

    @Query("SELECT * FROM backup_file ORDER BY seq")
    abstract fun observeAll(): Flow<List<BackupFileRow>>

    /** Returns the running number given. */
    @Insert
    abstract suspend fun insert(row: BackupFileRow): Long

    @Update
    abstract suspend fun update(row: BackupFileRow): Int

    @Query("DELETE FROM backup_file WHERE seq = :seq")
    abstract suspend fun delete(seq: Long): Int

    /** A record of a file that had this name before: Android gives a name only when no file has it. */
    @Query("DELETE FROM backup_file WHERE name = :name AND seq != :seq")
    abstract suspend fun deleteOtherOfName(
        name: String,
        seq: Long,
    )

    /** There is only ever one backup operation: a new one takes the place of the one that is over. */
    @Query("SELECT * FROM operation WHERE type = 'BACKUP' LIMIT 1")
    abstract suspend fun operation(): OperationRow?

    @Query("SELECT * FROM operation WHERE type = 'BACKUP' LIMIT 1")
    abstract fun observeOperation(): Flow<OperationRow?>

    @Query("DELETE FROM operation WHERE type = 'BACKUP'")
    abstract suspend fun deleteOperations()

    @Insert
    abstract suspend fun insertOperation(row: OperationRow)

    /** Changes nothing when the state is no longer [from] (DATA-35). */
    @Query(
        "UPDATE operation SET state = :to, owner = :owner, updated_at = :at, error_code = :error " +
            "WHERE id = :id AND state = :from",
    )
    @Suppress("LongParameterList") // One value for each column.
    abstract suspend fun move(
        id: Long,
        from: OperationState,
        to: OperationState,
        owner: String,
        at: Long,
        error: String?,
    ): Int

    /** How often in a row a process left the operation while it ran. */
    @Query("UPDATE operation SET attempts = :attempts WHERE id = :id")
    abstract suspend fun setAttempts(
        id: Long,
        attempts: Int,
    )

    /** A restore that is going on now; one that waits holds no lock and stops no backup. */
    @Query("SELECT EXISTS (SELECT 1 FROM operation WHERE type = 'RESTORE' AND state = 'RUNNING')")
    abstract suspend fun isRestoreRunning(): Boolean

    /** One that is going on, or waits to go on. */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM operation WHERE type = 'RESTORE' AND state IN ('RUNNING', 'WAITING', 'PAUSED'))",
    )
    abstract suspend fun isRestoreUnfinished(): Boolean

    /** What unfinished restores read, and the one that is done but for its settings, which are still to be saved. */
    @Query(
        "SELECT r.* FROM restore_state r JOIN operation o ON o.id = r.operation_id " +
            "WHERE r.source = 'BACKUP' AND (o.state IN ('WAITING', 'RUNNING', 'PAUSED') " +
            "OR (o.state = 'DONE' AND o.error_code = 'SETTINGS_NOT_SAVED'))",
    )
    abstract suspend fun unfinishedRestores(): List<RestoreStateRow>

    @Query("SELECT * FROM message_decision ORDER BY id")
    abstract suspend fun messageNotes(): List<MessageDecisionRow>

    @Query("SELECT * FROM send WHERE kind = :kind AND provider_id = :providerId")
    abstract suspend fun sendsAt(
        kind: MessageKind,
        providerId: Long,
    ): List<SendRow>
}
