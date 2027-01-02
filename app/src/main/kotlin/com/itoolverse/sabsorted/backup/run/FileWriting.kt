// One backup file: written from the phone, then read back whole.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.ContentEnd
import com.itoolverse.sabsorted.backup.ContentMessage
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.file.Written
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.parser.RULE_VERSION
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream

/** Ends a run for [problem]. */
internal class RunFailed(
    val problem: BackupProblem,
) : RuntimeException()

/** What is in a file that was written. */
internal class WrittenFile(
    val written: Written,
    val bytes: Long,
    val leftOutParts: Int,
    val notDownloaded: Int,
    val unreadable: Int,
    val tooLong: Int,
)

/** What the file says of the run that made it. */
internal class FileStamp(
    val createdAt: Long,
    val appVersion: String,
    val protection: Protection,
    /** Asked for after the last message, with the decisions and lists. */
    val settings: suspend () -> Map<String, String>,
)

private class CountingStream(
    out: OutputStream,
) : FilterOutputStream(out) {
    var count = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        count++
    }

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        out.write(b, off, len)
        count += len
    }
}

class FileWriting(
    private val content: PhoneContent,
    private val databases: DatabaseAccess,
    private val places: BackupPlaces,
    private val reader: BackupReader = BackupReader(),
) {
    /** [check] is run between two records, and throws to end the writing there. */
    internal suspend fun write(
        file: PlacedFile,
        stamp: FileStamp,
        check: suspend () -> Unit,
    ): WrittenFile {
        val out = places.write(file.uri) ?: throw RunFailed(BackupProblem.WRITE_FAILED)
        return CountingStream(out).use { stream ->
            BackupWriter(stream, stamp.protection, stamp.createdAt, stamp.appVersion).use { writer ->
                writer.write(BackupRecord.Manifest(stamp.createdAt, stamp.appVersion, RULE_VERSION, PRINT_RECIPE))
                val numbers = NoteNumbers(databases.notes())
                val messages =
                    content.messages { message ->
                        check()
                        writer.put(message)
                        numbers.add(message)
                    }
                val done = messages as? ContentEnd.Done ?: throw RunFailed(problemOf(messages))
                val decisions = databases.decisionRecords(numbers)
                val settings = stamp.settings()
                decisions.forEach {
                    check()
                    writer.write(it)
                }
                writer.write(BackupRecord.Settings(settings))
                val written = writer.finish()
                // Closing flushes to disk, and a failure of that has to be seen.
                writer.close()
                WrittenFile(written, stream.count, done.leftOutParts, done.notDownloaded, done.unreadable, done.tooLong)
            }
        }
    }

    private fun BackupWriter.put(message: ContentMessage) {
        write(message.record)
        message.parts.forEach { part ->
            part.open().use { part(message.record.n, part.index, part.size, it) }
        }
    }

    private fun problemOf(end: ContentEnd) =
        when (end) {
            ContentEnd.NoAccess -> BackupProblem.NO_ROLE
            ContentEnd.NoSpace -> BackupProblem.LOW_WORKING_STORAGE
            ContentEnd.StoreFailed, is ContentEnd.Done -> BackupProblem.STORE_UNREADABLE
        }

    /** Reads the whole of [file] and finds in it what was written, or ends the run. Gives the digest of it. */
    internal suspend fun verify(
        file: PlacedFile,
        stamp: FileStamp,
        written: Written,
        check: suspend () -> Unit,
    ): String {
        val unlock = (stamp.protection as? Protection.Passphrase)?.let { Unlock.Key(it.key) } ?: Unlock.None
        var records = 0

        fun open() = places.open(file.uri) ?: throw IOException("gone")
        var whole: DigestingStream? = null
        val isSame =
            try {
                val header = open().use(reader::header)
                val all = { DigestingStream(open()).also { whole = it } }
                val end =
                    reader.read(all, unlock) {
                        check()
                        records++
                    }
                header.hash.contentEquals(written.headerHash) &&
                    end is ReadEnd.Complete &&
                    end.messages == written.messages &&
                    records == written.records
            } catch (ignored: BackupFileException) {
                false
            }
        // A whole backup is read to its last byte, or the reader could not have told its last segment. Without that
        // there is no digest.
        return whole?.digest?.takeIf { isSame } ?: throw RunFailed(BackupProblem.CHECK_FAILED)
    }
}
