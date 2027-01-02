// The three places a backup file can be: a plain folder (Android 8 and 9), Android's media store (10 and later)
// and a folder the person picked.

package com.itoolverse.sabsorted.backup.run

import android.content.ContentResolver
import android.os.ParcelFileDescriptor
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

internal const val FOLDER_NAME = "SabSorted"
internal const val MIME_TYPE = "application/octet-stream"

/** One kind of folder. Every call may throw what Android throws. */
internal interface FolderFiles {
    fun isReady(): Boolean

    fun create(name: String): PlacedFile?

    fun write(uri: String): OutputStream?

    fun open(uri: String): InputStream?

    fun publish(file: PlacedFile): PlacedFile?

    /** True when [uri] names no file of [name] any more. */
    fun remove(
        uri: String,
        name: String,
    ): Boolean

    /** The size of the file, null where it is not told without reading it. */
    fun sizeOf(uri: String): Long?

    /** True only when the folder answered and holds no file at [uri]. */
    fun isAbsent(uri: String): Boolean

    /** The backups here, each with its size, null where that is not told. */
    fun list(): List<Listed>?
}

internal class Listed(
    val file: FoundFile,
    val size: Long?,
)

internal fun isBackupName(name: String) = name.startsWith(BACKUP_NAME_START) && name.endsWith(BACKUP_NAME_END)

/**
 * Whether [documentId], of a picked folder, is Documents itself; backups then go into a folder of ours in it.
 * Android 8's picker names Documents `home:`, later ones `primary:Documents`.
 */
internal fun isDocumentsRoot(documentId: String) =
    documentId == "home:" || documentId.trimEnd('/').equals("primary:Documents", ignoreCase = true)

/**
 * Whether the document [uri] is gone, when it was asked for and nothing was told: only a listing of its folder,
 * from [listing], that lacks it says so.
 */
internal fun isGone(
    uri: String,
    listing: () -> List<String>?,
): Boolean = listing()?.let { uri !in it } == true

/** Flushes to disk as it closes, once. A pipe, as some folders give, cannot be flushed that way. */
private class SyncedStream(
    private val file: FileOutputStream,
    private val isOnDisk: Boolean,
    private val alsoClose: AutoCloseable?,
) : FilterOutputStream(file) {
    private var isClosed = false

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) = file.write(b, off, len)

    override fun close() {
        if (isClosed) return
        isClosed = true
        try {
            file.flush()
            if (isOnDisk) file.fd.sync()
            file.close()
        } finally {
            alsoClose?.close()
        }
    }
}

internal fun syncedStream(file: java.io.File): OutputStream = SyncedStream(FileOutputStream(file), true, null)

internal fun ContentResolver.syncedStream(uri: android.net.Uri): OutputStream? {
    val descriptor: ParcelFileDescriptor = openFileDescriptor(uri, "wt") ?: return null
    return SyncedStream(FileOutputStream(descriptor.fileDescriptor), descriptor.statSize >= 0, descriptor)
}
