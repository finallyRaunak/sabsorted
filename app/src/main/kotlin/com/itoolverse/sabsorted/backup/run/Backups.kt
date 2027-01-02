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

    /** Android 8 and 9: the storage permission, which Documents needs there, is not given. */
    NEEDS_PERMISSION,

    /** No room where the backup is to go. */
    LOW_STORAGE,

    /** No room on the phone to set a picture aside while it is copied. */
    LOW_WORKING_STORAGE,
    STORE_UNREADABLE,
    WRITE_FAILED,
    CHECK_FAILED,
    TOO_MANY,
    OUT_OF_TIME,
    RESTORE_RUNNING,
    DATA_UNAVAILABLE,

    /** The phone holds no message, so no file is kept. Not a failure, and nothing is told of it. */
    NOTHING_TO_BACK_UP,
}

/**
 * [ASKED] is a tap of "Back up now", [CHANGE] follows a change of the switch, the passphrase or the folder, and
 * [AGAIN] is the further try of a backup that a process left. The others are the jobs.
 */
enum class RunReason(
    internal val isAutomatic: Boolean,
) {
    WEEKLY(true),
    OVERDUE(true),
    ASKED(false),
    CHANGE(false),
    AGAIN(true),
}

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
    /** What the last good backup is without. Null where that is not known. */
    val leftOutParts: Int?,
    val notDownloaded: Int?,
    val notSaved: Int?,
    val needsAnswer: Boolean,
    /** Since when there has been no good backup, once that is too long. */
    val overdueSince: Long?,
    /** Messages the last backup is without, as the store never gave them. */
    val unreadable: Int? = null,
    /** A backup file could not be confirmed to be what was made, so it, or an older one, was left alone. */
    val isFileUnconfirmed: Boolean = false,
    /** Messages the last backup holds whole and a restore cannot put back, as their text is too long. */
    val tooLong: Int? = null,
    /** Rules, list entries and chats the last backup is without, as a restore would not take them. */
    val choicesLeftOut: Int? = null,
    /**
     * Never on yet, and it will turn itself on: a page shows the switch as on, and [Backups.turnOff] switches it
     * off before that.
     */
    val willTurnOn: Boolean = false,
)

interface Backups {
    val status: Flow<BackupStatus>

    /**
     * For the start step of the app: removes what a run that died left, schedules the jobs, and asks once for a
     * backup that a process left unfinished.
     */
    suspend fun atStart()

    suspend fun turnOn(): Boolean

    /** Clears [typed]. False when it was refused or could not be kept. */
    suspend fun setPassphrase(
        typed: CharArray,
        hint: String?,
    ): Boolean

    suspend fun removePassphrase(): Boolean

    /** Waits for no run: an automatic one in hand ends between two steps. */
    suspend fun turnOff(): Boolean

    /**
     * Waits for no run: the one in hand sees the change between two steps and starts again.
     *
     * A call into the store or the folder that never returns cannot be ended. The run that made it then keeps
     * its turn: no new backup starts, and [setPassphrase], [removePassphrase], [answerDrop] and whatever stops
     * a run first (a restore) wait for it, until the process ends.
     */
    suspend fun useFolder(tree: Uri): Boolean

    fun backUpNow()

    suspend fun answerDrop(keepOld: Boolean)
}
