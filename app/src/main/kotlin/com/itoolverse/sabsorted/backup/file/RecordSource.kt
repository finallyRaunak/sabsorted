package com.itoolverse.sabsorted.backup.file

import java.io.IOException

/** Why a message of a file is passed over and counted. */
enum class SkipReason { UNREADABLE, NO_DATE, DRAFT, NOT_A_MESSAGE, OVER_LIMIT, UNKNOWN_RECORD }

/** How a reading ended. Only [Complete] says that the file is whole. */
sealed interface ReadEnd {
    class Complete(
        val messages: Int,
        val skipped: Map<SkipReason, Int>,
    ) : ReadEnd

    /** What came before [afterMessages] was proved good, one record at a time. */
    class Damaged(
        val afterMessages: Int,
        val skipped: Map<SkipReason, Int>,
    ) : ReadEnd
}

/** Messages, and for a backup decisions, to be taken into this phone. A file is a stranger's until it is checked. */
interface RecordSource {
    /** Tells this content again. Of a backup the hash of its header, of XML that of its whole content. */
    val id: ByteArray

    /**
     * From the first record, one at a time, each held only during [take]. Chunks follow their picture message.
     * Throws [BackupFileException], and nothing that quotes the file. Ends when its coroutine is cancelled.
     */
    suspend fun each(take: suspend (BackupRecord) -> Unit): ReadEnd
}

enum class FileProblem {
    NOT_A_BACKUP,
    NEWER_VERSION,
    BAD_HEADER,
    OVER_LIMIT,
    WRONG_PASSPHRASE_OR_DAMAGED,
    DAMAGED,
    TOO_LITTLE_MEMORY,
    UNREADABLE,
    NO_ROOM,
}

/** Names the [problem] only. It has no cause, which could quote the file. */
class BackupFileException(
    val problem: FileProblem,
) : IOException(problem.name)
