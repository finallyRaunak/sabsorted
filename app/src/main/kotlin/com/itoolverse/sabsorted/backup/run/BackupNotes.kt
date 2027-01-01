// The counts the Backup page shows of the last run. Counts and sizes only.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.data.db.SafeFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class RunCounts(
    val leftOutParts: Int = 0,
    val notDownloaded: Int = 0,
    val notSaved: Int = 0,
    /** The size of the last good file. */
    val lastBytes: Long = 0,
    /** Set while there was not enough room. */
    val bytesNeeded: Long? = null,
    val bytesFree: Long? = null,
    /** Messages left out as the store never gave them. */
    val unreadable: Int = 0,
    /** Why an automatic backup was last tried, and on which day of the phone's calendar. */
    val triedFor: DueFor? = null,
    val triedDay: Long? = null,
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
                listOf(leftOutParts, notDownloaded, notSaved, lastBytes) +
                    listOf(bytesNeeded, bytesFree, unreadable, triedFor, triedDay)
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
                values[0].toInt(),
                values[1].toInt(),
                values[2].toInt(),
                values[3].toLong(),
                values[4].toLongOrNull(),
                values[5].toLongOrNull(),
                values.getOrNull(6)?.toInt() ?: 0,
                DueFor.entries.firstOrNull { it.name == values.getOrNull(7) },
                values.getOrNull(8)?.toLongOrNull(),
            )
        }.getOrDefault(RunCounts())
}
