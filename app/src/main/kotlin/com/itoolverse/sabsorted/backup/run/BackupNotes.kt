// What is noted of the last run, beside the record of each file. Counts and sizes only.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.data.db.SafeFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class RunCounts(
    /** The size of the last good file. */
    val lastBytes: Long = 0,
    /** Set while there was not enough room. */
    val bytesNeeded: Long? = null,
    val bytesFree: Long? = null,
    /** Why an automatic backup was last tried, and on which day of the phone's calendar. */
    val triedFor: DueFor? = null,
    val triedDay: Long? = null,
    /** A backup file could not be confirmed to be what was made. */
    val isFileUnconfirmed: Boolean = false,
    /** The last good backup was found to be gone, and no new one was made since. */
    val isLastGone: Boolean = false,
    /** Set when clearing away old files ran out of time: records whose file was read whole by then. */
    val confirmed: Set<Long> = emptySet(),
)

interface BackupNotes {
    val counts: StateFlow<RunCounts>

    fun write(counts: RunCounts)
}

private const val SEPARATOR = ","

/** In a small private file. One that cannot be read counts as nothing noted. */
class FileBackupNotes(
    private val file: File,
    private val files: SafeFiles = SafeFiles(),
) : BackupNotes {
    private val held by lazy { MutableStateFlow(read()) }

    override val counts: StateFlow<RunCounts> get() = held

    override fun write(counts: RunCounts) {
        held.value = counts
        val values =
            with(counts) {
                val seqs = confirmed.joinToString(" ")
                listOf(lastBytes, bytesNeeded, bytesFree, triedFor, triedDay, isFileUnconfirmed, isLastGone, seqs)
            }
        runCatching {
            files.folderOf(file).mkdirs()
            files.replace(file, values.joinToString(SEPARATOR) { it?.toString().orEmpty() })
        }
    }

    @Suppress("MagicNumber") // The places of write.
    private fun read(): RunCounts =
        runCatching {
            val values = file.readText().split(SEPARATOR)
            RunCounts(
                values[0].toLong(),
                values[1].toLongOrNull(),
                values[2].toLongOrNull(),
                DueFor.entries.firstOrNull { it.name == values[3] },
                values[4].toLongOrNull(),
                values[5].toBoolean(),
                values[6].toBoolean(),
                values
                    .getOrNull(7)
                    .orEmpty()
                    .split(" ")
                    .mapNotNull { it.toLongOrNull() }
                    .toSet(),
            )
        }.getOrDefault(RunCounts())
}
