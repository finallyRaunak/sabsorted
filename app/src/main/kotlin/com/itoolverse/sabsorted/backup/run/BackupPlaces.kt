// Where backup files are made and found: the Documents folder, or the one the person picked.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.data.user.BackupFileRow
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A file just made. [name] is what Android gave it, which may not be what was asked. */
class PlacedFile(
    val uri: String,
    val name: String,
) {
    override fun toString() = "PlacedFile(hidden)"
}

/** [isPending]: Android still hides it from other apps, as its backup was not finished. */
class FoundFile(
    val uri: String,
    val name: String,
    val isPending: Boolean = false,
) {
    override fun toString() = "FoundFile(hidden)"
}

/** [needsFolder]: what is here may not be all, and the person has to pick the folder to show the rest. */
class FoundFiles(
    val files: List<FoundFile>,
    val needsFolder: Boolean,
)

/** Every call blocks. A [uri] is the text of what Android gave. */
@Suppress("TooManyFunctions") // One for each thing done with a file.
interface BackupPlaces {
    /** The folder is there and may be written. */
    fun isReady(): Boolean

    /** Android 8 and 9 only: the folder is Documents, and storage was not allowed. */
    fun needsPermission(): Boolean = false

    /** A new, empty file, hidden from other apps where Android allows that. Never over one that is there. */
    fun create(name: String): PlacedFile?

    /** Closing what this gives flushes the file to disk. */
    fun write(uri: String): OutputStream?

    fun open(uri: String): InputStream?

    /** Shows the file to others. Gives it with the name it has then, which Android may change, or null. */
    fun publish(file: PlacedFile): PlacedFile?

    /**
     * Removes the file of [record]; one whose address was never saved is removed only when it is empty. True when
     * no file of ours is left there, false when that could not be told.
     */
    fun remove(record: BackupFileRow): Boolean

    fun find(): FoundFiles

    /**
     * Whether the file of [record] is certainly not there: its folder answered and does not hold it. False when
     * that is not known. Reads no file.
     */
    fun isGone(record: BackupFileRow): Boolean

    /** The size of the file, null where it is not told without reading it. */
    fun sizeOf(uri: String): Long?

    /** Null when that cannot be told. */
    fun freeBytes(): Long?

    /** Takes the lasting right to the folder [tree]. */
    fun useFolder(tree: String): Boolean
}

internal const val BACKUP_NAME_START = "sabsorted-backup-"
internal const val BACKUP_NAME_END = ".ssbak"

private val NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT)

/** By the phone's local time, with a number when [taken] holds that name already. */
internal fun backupName(
    nowMs: Long,
    zone: ZoneId,
    taken: Set<String>,
): String {
    val start = BACKUP_NAME_START + NAME_TIME.format(Instant.ofEpochMilli(nowMs).atZone(zone))
    return generateSequence(1) { it + 1 }
        .map { if (it == 1) start + BACKUP_NAME_END else "$start-$it$BACKUP_NAME_END" }
        .first { it !in taken }
}
