// Removing messages for good: "Delete forever" and the emptying of the recycle bin (DATA-22, DATA-40).

package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.messaging.send.Forgotten

/** Why automatic removal removes nothing for now. */
enum class RemovalWait {
    NO_ROLE,

    /** A restore or import is not finished. */
    RESTORE,

    /** Until the person opens the recycle bin or confirms the limit. */
    SUSPENDED,
    LIMIT_NOT_CONFIRMED,

    /** The clock jumped. */
    CLOCK,

    /** The settings cannot be read. */
    SETTINGS,

    /** Something of the app's own cannot be read. */
    UNAVAILABLE,
}

/**
 * What became of the messages of one "Delete forever". [kept] are no longer what was asked for, as a message taken
 * out of the bin in between; [waiting] are tried again later, as one that is being sent.
 */
data class RemovalEnd(
    val removed: Int = 0,
    val kept: Int = 0,
    val waiting: Int = 0,
    val stopped: RemovalWait? = null,
)

interface Removal {
    /** Only messages that are in the recycle bin, and only the very ones shown, are removed. */
    suspend fun deleteForever(messages: List<MessageHandle>): RemovalEnd

    /** Removes what has been in the bin for the confirmed time. */
    suspend fun emptyDue()

    /** Goes on with removals that are not finished. */
    suspend fun recover()

    /** With "Delete old codes" on, moves them to the bin. It removes nothing. */
    suspend fun binOldCodes()

    /** The person chose or confirmed [limit]. False when it could not be saved. */
    suspend fun confirmLimit(limit: BinLimit): Boolean

    suspend fun waitsBecause(): RemovalWait?
}

/** Ends the fetching of a picture message. False when it must not be deleted now. */
fun interface DownloadEnder {
    suspend fun end(
        message: MessageRef,
        stillDue: suspend () -> Boolean,
    ): Boolean
}

/** What removal asks of sending. */
interface RemovalSends {
    suspend fun forget(
        ref: MessageRef,
        exactPrint: String,
    ): Forgotten

    /** Takes away what is told of sends that are gone. */
    suspend fun look()
}

/** Ends a running backup, does [work], and lets the backup go on. */
interface BackupPause {
    suspend fun <T> stopFor(work: suspend () -> T): T
}
