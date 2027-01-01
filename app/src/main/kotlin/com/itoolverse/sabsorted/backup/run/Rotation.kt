// Which backup files stay. Only files with a record of ours are ever removed, in the order of their running
// number, never by date or name.

package com.itoolverse.sabsorted.backup.run

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupHeader
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.RestoreStateRow
import java.io.FileNotFoundException
import java.util.Base64
import java.util.Locale

private const val KEPT = 2

/** Called only while the backup lock is held, so that no run is writing a file. */
class Rotation(
    private val databases: DatabaseAccess,
    private val places: BackupPlaces,
    private val reader: BackupReader = BackupReader(),
) {
    /** Removes what a run that did not end well left: its file and its record. */
    suspend fun dropUnfinished() {
        records().filter { it.verifiedAt == null }.forEach { remove(it) }
    }

    /**
     * Keeps the newest two good backups. While the person is asked about a much smaller one, those from before
     * it are kept too, and the newest two of the others.
     *
     * Nothing is removed on the word of a record: the files to be kept are looked at first. The record of one
     * that is gone goes, and this time nothing older does.
     */
    suspend fun rotate() {
        val good = records().filter { it.verifiedAt != null }
        val from = good.firstOrNull { it.needsAnswer }?.seq ?: 0
        val newer = good.filter { it.seq >= from }
        val older = newer.dropLast(KEPT)
        if (older.isEmpty()) return
        val seen = newer.takeLast(KEPT).associateWith(::look)
        if (seen.values.all { it == Look.THERE }) {
            older.forEach { remove(it) }
        } else if (places.isReady()) {
            // With the folder itself away, every file seems gone.
            seen.filterValues { it == Look.GONE }.keys.forEach { forget(it.seq) }
        }
    }

    private enum class Look { THERE, GONE, UNTOLD }

    // Gone: no file, or one that is not this backup. Untold: it could not be asked.
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Their messages would name the file.
    private fun look(record: BackupFileRow): Look {
        val uri = record.uri ?: return Look.GONE
        return try {
            val header = places.open(uri)?.use(reader::header)
            if (header?.createdAt == record.createdAt) Look.THERE else Look.GONE
        } catch (missing: FileNotFoundException) {
            Look.GONE
        } catch (refused: BackupFileException) {
            if (refused.problem == FileProblem.UNREADABLE) Look.UNTOLD else Look.GONE
        } catch (unknown: Exception) {
            Look.UNTOLD
        }
    }

    /** With [keepOld] the backups from before the drop lose their records, so that the app never removes them. */
    suspend fun answer(keepOld: Boolean) {
        databases.requireUser { db ->
            db.withWriteTransaction {
                val dao = db.backups()
                val all = dao.all()
                val mark = all.firstOrNull { it.needsAnswer } ?: return@withWriteTransaction
                if (keepOld) all.filter { it.seq < mark.seq }.forEach { dao.delete(it.seq) }
                all.filter { it.needsAnswer }.forEach { dao.update(it.copy(needsAnswer = false)) }
            }
        }
        rotate()
    }

    private suspend fun records() = databases.requireUser { it.backups().all() }

    private suspend fun remove(record: BackupFileRow) {
        val restores = databases.requireUser { it.backups().unfinishedRestores() }
        val header = headerOf(record)
        if (restores.any { it.mayRead(record, header) }) return
        // A file made at another time has taken this address: it is not ours, and only the record goes.
        val isAnother = header != null && header.createdAt != record.createdAt
        if (!isAnother && !places.remove(record)) return
        forget(record.seq)
    }

    // The mark goes to the next newer record in the same write, so it is never lost with the file.
    private suspend fun forget(seq: Long) {
        databases.requireUser { db ->
            db.withWriteTransaction {
                val dao = db.backups()
                val all = dao.all()
                val isMarked = all.any { it.seq == seq && it.needsAnswer }
                dao.delete(seq)
                if (isMarked) {
                    all.firstOrNull { it.seq > seq && it.verifiedAt != null }?.let {
                        dao.update(it.copy(needsAnswer = true))
                    }
                }
            }
        }
    }

    // A file that cannot be read says nothing of itself.
    private fun headerOf(record: BackupFileRow): BackupHeader? =
        record.uri?.let { uri -> runCatching { places.open(uri)?.use(reader::header) }.getOrNull() }

    // By its address, or by the hash of its header: the person may have picked it under another address. A good
    // backup that cannot be read now may be that file too.
    private fun RestoreStateRow.mayRead(
        record: BackupFileRow,
        header: BackupHeader?,
    ): Boolean =
        fileUri == record.uri ||
            if (header == null) record.verifiedAt != null else isHashOf(headerHash, header.hash)

    private fun isHashOf(
        stored: String,
        hash: ByteArray,
    ) = stored.equals(hash.joinToString("") { "%02x".format(Locale.ROOT, it) }, ignoreCase = true) ||
        stored.trimEnd('=') == Base64.getUrlEncoder().withoutPadding().encodeToString(hash) ||
        stored.trimEnd('=') == Base64.getEncoder().withoutPadding().encodeToString(hash)
}
