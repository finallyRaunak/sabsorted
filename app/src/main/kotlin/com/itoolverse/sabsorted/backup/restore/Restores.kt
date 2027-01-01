// What the rest of the app asks of a restore, and of an import of XML, which is the same work.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.RestoreSource
import kotlinx.coroutines.flow.Flow

/** The file the person chose. [uri] is what Android gave for it, and is never shown or logged. */
class FileToRestore(
    val source: RestoreSource,
    val uri: String,
) {
    override fun toString() = "FileToRestore($source)"
}

/** Why a restore waits or ended. Only these names are ever saved of a failure. */
enum class RestoreProblem {
    NO_ROLE,
    STORAGE_FULL,

    /** Not there, no longer to be read, or no longer the file that was agreed to. */
    FILE_UNREADABLE,
    FILE_BROKEN,

    /** The key kept for going on can no longer be read. */
    PASSPHRASE_NEEDED,
    STORE_UNREADABLE,
    DATA_UNAVAILABLE,

    /** The person stopped it, or chose another file. */
    ENDED,

    /** Only beside a finished restore: the file's settings were asked for and could not be saved. */
    SETTINGS_NOT_SAVED,
}

class RestoreCounts(
    val inFile: Int,
    /** How many of the file's messages are on the phone, not how many the phone has. */
    val onPhone: Int,
    val toAdd: Int,
    val skippedInFile: Map<SkipReason, Int>,
    val leftOutParts: Int,
)

sealed interface Looked {
    /** [isDamaged]: only the counted messages can be taken, and no choice or setting. */
    class Ready(
        val file: FileToRestore,
        val counts: RestoreCounts,
        val isDamaged: Boolean,
        /** Tells the file again. */
        internal val id: ByteArray,
        /** Of a protected file. */
        internal val key: BackupKey?,
    ) : Looked

    class Refused(
        val problem: FileProblem,
    ) : Looked

    /** The phone could not be asked: no role, or a database or the store did not answer. */
    class Unable(
        val problem: RestoreProblem,
    ) : Looked
}

/**
 * [state] is null while there was no restore in this process. [toAdd] is how many of the file's messages were
 * not on the phone when this restore first counted, and [added] how many of those are on it now.
 */
@Suppress("LongParameterList") // One for each thing a screen shows.
class RestoreProgress(
    val state: OperationState? = null,
    val problem: RestoreProblem? = null,
    val added: Int = 0,
    /** Records of the file passed over, as too long or not to be read. */
    val skipped: Int = 0,
    val toAdd: Int = 0,
    /** Senders the file's blocks newly block, whose messages are now under Blocked. */
    val blockedSenders: Int = 0,
    /** Decisions of the file left out, as they name something this version does not know. */
    val choicesSkipped: Int = 0,
    /** Messages of the file the phone had before this restore added the first. */
    val alreadyHere: Int = 0,
    /** Messages the store would not take. */
    val refused: Int = 0,
)

interface Restores {
    /** Counts only. Nothing on the phone changes. */
    suspend fun look(
        source: FileToRestore,
        unlock: Unlock,
    ): Looked

    /**
     * Writes the restore down, after the person agreed, and has it run. False when that did not happen. A
     * damaged file needs [messagesOnly].
     */
    suspend fun begin(
        looked: Looked,
        withSettings: Boolean,
        messagesOnly: Boolean = false,
    ): Boolean

    /** Does what is left of an unfinished restore. Returns when it is done, waits or failed. */
    suspend fun goOn()

    /** Ends an unfinished restore, between two messages. What was added stays. */
    suspend fun stop()

    /**
     * Saves the settings of a finished restore whose write failed. False when they are still not saved, or none
     * are waiting. After a new start, [unlock] first where the phone kept no key.
     */
    suspend fun retrySettings(): Boolean

    /** Takes the passphrase of an unfinished restore again. False when it does not open that file. */
    suspend fun unlock(unlock: Unlock): Boolean

    val progress: Flow<RestoreProgress>

    /** The wait for storage that was asked for is over: it counts towards the most there are for a restore. */
    suspend fun countRoomWait()

    /** True also when that cannot be told, as nothing may then be removed for good. */
    suspend fun isUnfinished(): Boolean
}
