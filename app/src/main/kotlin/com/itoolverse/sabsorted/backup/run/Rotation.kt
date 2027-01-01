// Which backup files stay. Only files with a record of ours are ever removed, in the order of their running
// number, never by date or name.

package com.itoolverse.sabsorted.backup.run

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupHeader
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.KeyFile
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.RestoreStateRow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Base64
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

private const val KEPT = 2
private const val BUFFER_BYTES = 64 * 1024

/** Something waits for the backup lock: the files are left for the next time. */
private class GiveWay : RuntimeException()

/** Called only while the backup lock is held, so that no run is writing a file. */
@Suppress("TooManyFunctions") // One for each way a file is looked at, kept or removed.
class Rotation(
    private val databases: DatabaseAccess,
    private val places: BackupPlaces,
    private val keyFile: KeyFile,
    private val notes: BackupNotes,
    private val reader: BackupReader = BackupReader(),
    /** Told when the file a question was about is gone, and no other takes the question over. */
    private val onUnasked: suspend () -> Unit = {},
) {
    /** Removes what a run that did not end well left: its file and its record. */
    suspend fun dropUnfinished() {
        records().filter { it.verifiedAt == null }.forEach { drop(it) }
    }

    // Read whole in this process, and not yet saved as such: that is done only when time runs out.
    private val read = mutableSetOf<Long>()

    /** The file of [seq] was just written and read back whole. */
    fun made(seq: Long) {
        read += seq
    }

    /**
     * Drops the record of the last good backup while its file is certainly gone, so that it is not shown as
     * there, and notes that a new one is due. Asks the folder only: no file is read.
     */
    suspend fun dropGone() {
        while (true) {
            val last = records().lastOrNull { it.verifiedAt != null } ?: return
            // A listing may be of a folder that is still being filled: the file itself is asked too.
            if (!places.isGone(last) || !isNotFound(last)) return
            noteGone()
            forget(last.seq)
        }
    }

    private fun isNotFound(record: BackupFileRow): Boolean {
        val uri = record.uri ?: return false
        return try {
            places.open(uri)?.close()
            false
        } catch (ignored: FileNotFoundException) {
            true
        } catch (ignored: IOException) {
            false
        } catch (ignored: SecurityException) {
            false
        }
    }

    private fun noteGone() = notes.write(notes.counts.value.copy(isLastGone = true))

    /**
     * Keeps the newest two good backups. While the person is asked about a much smaller one, those from before
     * it are kept too, and the newest two of the others.
     *
     * Nothing is removed on the word of a record. The files to be kept are read whole first, and one that is to
     * go is removed only when it is certainly the file recorded. In doubt it stays, which the status tells.
     * [isStopped] is asked while files are read: they are large, and nothing is to wait for that.
     *
     * One that is cut short saves which kept files it had read, and the next one only sees that they are still
     * there. Each one then gets further, until one comes to its end.
     */
    suspend fun rotate(isStopped: () -> Boolean = { false }) {
        try {
            prune(isStopped)
        } catch (ignored: GiveWay) {
            saveRead() // The next rotation goes on from there.
        } catch (cancelled: CancellationException) {
            saveRead()
            throw cancelled
        }
    }

    private suspend fun prune(isStopped: () -> Boolean) {
        val good = records().filter { it.verifiedAt != null }
        val from = good.firstOrNull { it.needsAnswer }?.seq ?: 0
        val newer = good.filter { it.seq >= from }
        val older = newer.dropLast(KEPT)
        if (older.isEmpty()) return forgetRead()
        val seen = newer.takeLast(KEPT).associateWith { look(it, isKept = true, isStopped) }
        var isDoubted = false
        if (seen.values.all { it == Look.SAME }) {
            older.forEach { isDoubted = removeOld(it, isStopped) || isDoubted }
        } else {
            isDoubted = true
            // With the folder itself away, every file seems gone.
            if (places.isReady()) {
                if (seen[newer.last()] == Look.GONE) noteGone()
                seen.filterValues { it == Look.OTHER || it == Look.GONE }.keys.forEach { forget(it.seq) }
            }
        }
        val counts = notes.counts.value
        if (counts.isFileUnconfirmed != isDoubted) notes.write(counts.copy(isFileUnconfirmed = isDoubted))
        forgetRead()
    }

    private fun saveRead() {
        val counts = notes.counts.value
        notes.write(counts.copy(confirmed = counts.confirmed + read))
    }

    private fun forgetRead() {
        read.clear()
        val counts = notes.counts.value
        if (counts.confirmed.isNotEmpty()) notes.write(counts.copy(confirmed = emptySet()))
    }

    /** [OTHER]: a file is there and is not the one recorded. [UNTOLD]: it could not be asked. */
    private enum class Look { SAME, OTHER, GONE, UNTOLD }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Their messages would name the file.
    private suspend fun look(
        record: BackupFileRow,
        isKept: Boolean,
        isStopped: () -> Boolean,
    ): Look {
        val uri = record.uri ?: return Look.GONE
        return try {
            val found = compare(record, uri, isKept, isStopped)
            if (isKept && found == Look.SAME) read += record.seq
            found
        } catch (missing: FileNotFoundException) {
            // Android says this too of a file it will not open. One that the folder still lists is there.
            if (places.isGone(record)) Look.GONE else Look.UNTOLD
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (stopped: GiveWay) {
            throw stopped
        } catch (refused: BackupFileException) {
            if (refused.problem == FileProblem.UNREADABLE) Look.UNTOLD else Look.OTHER
        } catch (unknown: Exception) {
            Look.UNTOLD
        }
    }

    private fun isReadBefore(seq: Long): Boolean {
        val cut = notes.counts.value.confirmed
        return cut.isNotEmpty() && (seq in cut || seq in read)
    }

    private suspend fun compare(
        record: BackupFileRow,
        uri: String,
        isKept: Boolean,
        isStopped: () -> Boolean,
    ): Look =
        when {
            // After a clearing that ran out of time, the header of a file to be kept that was read tells that it
            // is still there.
            isKept && isReadBefore(record.seq) -> {
                if (headerAt(uri).createdAt == record.createdAt) Look.SAME else Look.OTHER
            }

            record.digest == null -> {
                lookByHeader(record, uri, isKept, isStopped)
            }

            contentOf(uri, isStopped).digest == record.digest -> {
                Look.SAME
            }

            else -> {
                Look.OTHER
            }
        }

    // For a record without a digest: the time in its header, and its size.
    private suspend fun lookByHeader(
        record: BackupFileRow,
        uri: String,
        isKept: Boolean,
        isStopped: () -> Boolean,
    ): Look {
        val header = headerAt(uri)
        return when {
            header.createdAt != record.createdAt -> Look.OTHER
            record.bytes == null -> if (isKept) readThrough(uri, header) else Look.SAME
            contentOf(uri, isStopped).length == record.bytes -> Look.SAME
            else -> Look.OTHER
        }
    }

    // No answer is not "not found": it throws what is taken as "could not be asked".
    private fun opened(uri: String) = places.open(uri) ?: throw IOException()

    private fun headerAt(uri: String) = opened(uri).use(reader::header)

    private suspend fun contentOf(
        uri: String,
        isStopped: () -> Boolean,
    ): DigestingStream {
        val stream = DigestingStream(opened(uri))
        stream.use {
            val buffer = ByteArray(BUFFER_BYTES)
            while (it.read(buffer) >= 0) {
                currentCoroutineContext().ensureActive()
                if (isStopped()) throw GiveWay()
            }
        }
        return stream
    }

    // Without a size to compare, the whole of it is read as a restore would.
    private suspend fun readThrough(
        uri: String,
        header: BackupHeader,
    ): Look {
        val key = (keyFile.read() as? Protection.Passphrase)?.key
        val unlock =
            when {
                !header.protected -> Unlock.None
                key != null && key.salt.contentEquals(header.salt) -> Unlock.Key(key)
                else -> return Look.UNTOLD
            }
        val end = reader.read({ opened(uri) }, unlock) {}
        return if (end is ReadEnd.Complete) Look.SAME else Look.OTHER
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

    // True when it could not be confirmed to be the file recorded, and so was not removed.
    private suspend fun removeOld(
        record: BackupFileRow,
        isStopped: () -> Boolean,
    ): Boolean {
        val found = look(record, isKept = false, isStopped)
        when (found) {
            // Asked after the file was read, which takes long enough for a restore to begin.
            Look.SAME -> if (!isRead(record, headerOf(record)) && places.remove(record)) forget(record.seq)

            // Another file took its place, or it was changed: it stays, and only the record goes.
            Look.OTHER -> forget(record.seq)

            Look.GONE -> if (places.isReady()) forget(record.seq)

            Look.UNTOLD -> Unit
        }
        return found == Look.OTHER || found == Look.UNTOLD
    }

    // A file that never was good: removed by its name.
    private suspend fun drop(record: BackupFileRow) {
        val header = headerOf(record)
        if (isRead(record, header)) return
        // A file made at another time has taken this address: it is not ours, and only the record goes.
        val isAnother = header != null && header.createdAt != record.createdAt
        if (!isAnother && !places.remove(record)) return
        forget(record.seq)
    }

    private suspend fun isRead(
        record: BackupFileRow,
        header: BackupHeader?,
    ) = databases.requireUser { it.backups().unfinishedRestores() }.any { it.mayRead(record, header) }

    // The mark goes to the next newer record in the same write, so it is never lost with the file.
    private suspend fun forget(seq: Long) {
        val isUnasked =
            databases.requireUser { db ->
                db.withWriteTransaction {
                    val dao = db.backups()
                    val all = dao.all()
                    val isMarked = all.any { it.seq == seq && it.needsAnswer }
                    val next = all.firstOrNull { it.seq > seq && it.verifiedAt != null }
                    dao.delete(seq)
                    if (isMarked && next != null) dao.update(next.copy(needsAnswer = true))
                    isMarked && next == null
                }
            }
        if (isUnasked) onUnasked()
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
