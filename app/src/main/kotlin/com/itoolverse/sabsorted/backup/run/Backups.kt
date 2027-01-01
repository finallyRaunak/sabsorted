// What the rest of the app asks of backups, and what it is told.

package com.itoolverse.sabsorted.backup.run

import android.net.Uri
import com.itoolverse.sabsorted.backup.file.KeyState
import kotlinx.coroutines.flow.Flow

/** Why a run did not end with a backup. Kept by name as the operation's error code. */
enum class BackupProblem {
    NO_ROLE,
    NO_KEY,
    NO_FOLDER,
    LOW_STORAGE,
    STORE_UNREADABLE,
    WRITE_FAILED,
    CHECK_FAILED,
    TOO_MANY,
    OUT_OF_TIME,
    RESTORE_RUNNING,
    DATA_UNAVAILABLE,
}

enum class RunReason { WEEKLY, OVERDUE, ASKED }

sealed interface RunEnd {
    data object Done : RunEnd

    /** Backup is off, or not due. */
    data object NotWanted : RunEnd

    /** Another run is going on, and is the one there is. */
    data object Busy : RunEnd

    data class Failed(
        val problem: BackupProblem,
    ) : RunEnd
}

interface BackupRunner {
    /** [outOfTime] is asked when the run is cancelled: whether that is because its time as a job was up. */
    suspend fun run(
        reason: RunReason,
        outOfTime: () -> Boolean = { false },
    ): RunEnd

    /** Ends a running backup between two records, does [work], and lets the backup start again. */
    suspend fun <T> stopFor(work: suspend () -> T): T
}

enum class BackupState { OFF, IDLE, RUNNING, PAUSED, FAILED }

@Suppress("LongParameterList") // What the Backup page shows.
data class BackupStatus(
    val state: BackupState,
    val isOn: Boolean,
    val key: KeyState,
    val lastGoodAt: Long?,
    /** Whether the last good file is protected: what the key says now may not be true of it. */
    val lastGoodProtected: Boolean?,
    val problem: BackupProblem?,
    val bytesNeeded: Long?,
    val bytesFree: Long?,
    val leftOutParts: Int,
    val notDownloaded: Int,
    val notSaved: Int,
    val needsAnswer: Boolean,
    /** Since when there has been no good backup, once that is too long. */
    val overdueSince: Long?,
    /** Messages the last backup is without, as the store never gave them. */
    val unreadable: Int = 0,
)

interface Backups {
    val status: Flow<BackupStatus>

    suspend fun turnOn(): Boolean

    /** Clears [typed]. False when it was refused or could not be kept. */
    suspend fun setPassphrase(
        typed: CharArray,
        hint: String?,
    ): Boolean

    suspend fun removePassphrase(): Boolean

    suspend fun turnOff(): Boolean

    suspend fun useFolder(tree: Uri): Boolean

    fun backUpNow()

    suspend fun answerDrop(keepOld: Boolean)
}
