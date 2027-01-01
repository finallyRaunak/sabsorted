// Finds the backups the app can see, newest first, so that a restore can offer one without the person choosing a
// file (BACKUP-13). Only the open header of each is read. Nothing is changed or removed.
//
// "Newest" goes by the time the file itself tells, else by the time in its name. Android's own date of a file is
// not used, as copying a file changes it.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.run.BackupPlaces
import com.itoolverse.sabsorted.backup.run.FoundFile
import com.itoolverse.sabsorted.backup.run.isBackupName
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.RestoreSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// The app keeps at most four, so more than this are copies. Those with the newest names are read.
private const val MOST_FILES = 50

private val NAME_TIME = Regex("""\d{4}-\d{2}-\d{2}-\d{4}""")
private val NAME_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT)

/** [madeAtMs] is null when neither the file nor its name tells, or when the file cannot be opened. */
class FoundBackup(
    val file: FileToRestore,
    val name: String,
    val madeAtMs: Long?,
) {
    override fun toString() = "FoundBackup(hidden)"
}

/** [needsFolder]: there may be more, which the person has to pick the folder to show. */
class FoundBackups(
    val newestFirst: List<FoundBackup>,
    val needsFolder: Boolean,
)

private class Candidate(
    val backup: FoundBackup,
    val isOpened: Boolean,
)

// A file that cannot be opened goes last, whatever its name says.
private val NEWEST_FIRST =
    compareByDescending<Candidate> { it.isOpened }
        .thenByDescending { it.backup.madeAtMs ?: Long.MIN_VALUE }
        .thenByDescending { it.backup.name }

class BackupFinder(
    private val places: BackupPlaces,
    private val dispatcher: CoroutineDispatcher,
    /** This install's records of the files it made. Empty where they cannot be read: every file is then listed. */
    private val records: suspend () -> List<BackupFileRow>,
    /** The names hold local time. */
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val reader: BackupReader = BackupReader(),
) {
    suspend fun find(): FoundBackups =
        withContext(dispatcher) {
            val found = places.find()
            // Read after the folder, so that a file listed has its record by now.
            val unfinished = records().filter { it.verifiedAt == null }
            val newest =
                found.files
                    .filter { isBackupName(it.name) && !it.isPending && !it.isOneOf(unfinished) }
                    .sortedWith(compareByDescending<FoundFile> { timeIn(it.name) }.thenByDescending { it.name })
                    .take(MOST_FILES)
            val looked =
                newest.mapNotNull {
                    currentCoroutineContext().ensureActive()
                    look(it, unfinished)
                }
            FoundBackups(looked.sortedWith(NEWEST_FIRST).map { it.backup }, found.needsFolder)
        }

    // Only MediaStore hides a file being written. Elsewhere, and after an end between showing it and saying that it
    // is good, our own record tells. A record has no address for a moment after the file is made: its name then.
    // The same file under another address is told by its name and time, once it was opened.
    private fun FoundFile.isOneOf(records: List<BackupFileRow>) =
        records.any { if (it.uri == null) it.name == name else it.uri == uri }

    // As one made by path on Android 8 or 9 and listed through the picked folder, or a folder picked again.
    private fun FoundFile.isOneOf(
        records: List<BackupFileRow>,
        madeAt: Long,
    ) = records.any { it.name == name && it.createdAt == madeAt }

    /** The one to offer when [file] was refused, or null when there is none older. */
    suspend fun olderThan(file: FileToRestore): FoundBackup? {
        val all = find().newestFirst
        val at = all.indexOfFirst { it.file.uri == file.uri }
        if (at >= 0) return all.getOrNull(at + 1)
        // Chosen through the system's picker, which gives another address: its own time then says what is older.
        val madeAt = withContext(dispatcher) { runCatching { headerTime(file.uri) }.getOrNull() }
        return madeAt?.let { time -> all.firstOrNull { it.madeAtMs != null && it.madeAtMs < time } }
    }

    // Null for an empty file. Any other with our name is listed, also where not even its first bytes are right, so
    // that the person is told of a damaged one.
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What Android throws would name the file.
    private fun look(
        found: FoundFile,
        unfinished: List<BackupFileRow>,
    ): Candidate? {
        fun listed(
            madeAt: Long?,
            isOpened: Boolean = true,
        ) = Candidate(FoundBackup(FileToRestore(RestoreSource.BACKUP, found.uri), found.name, madeAt), isOpened)

        return try {
            val madeAt = headerTime(found.uri)
            when {
                madeAt == null -> listed(null, isOpened = false)
                found.isOneOf(unfinished, madeAt) -> null
                else -> listed(madeAt)
            }
        } catch (refused: BackupFileException) {
            when (refused.problem) {
                FileProblem.NOT_A_BACKUP -> {
                    // Opened once more, and it may be gone by now.
                    when (runCatching { isEmpty(found.uri) }.getOrNull()) {
                        true -> null
                        false -> listed(timeIn(found.name))
                        null -> listed(null, isOpened = false)
                    }
                }

                FileProblem.UNREADABLE -> {
                    listed(null, isOpened = false)
                }

                // Damaged, or of a newer version.
                else -> {
                    listed(timeIn(found.name))
                }
            }
        } catch (failed: Exception) {
            listed(null, isOpened = false)
        }
    }

    // Null when there is nothing to open.
    private fun headerTime(uri: String): Long? = places.open(uri)?.use { reader.header(it).createdAt }

    private fun isEmpty(uri: String) = places.open(uri)?.use { it.read() < 0 } ?: true

    private fun timeIn(name: String): Long? {
        val text = NAME_TIME.find(name)?.value ?: return null
        return runCatching {
            LocalDateTime
                .parse(text, NAME_TIME_FORMAT)
                .atZone(zone())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
}
