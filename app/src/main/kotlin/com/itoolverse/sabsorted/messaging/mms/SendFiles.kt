package com.itoolverse.sabsorted.messaging.mms

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val FOLDER = "mms_send"
private const val PART_WRITTEN = ".tmp"
private const val BUFFER_BYTES = 64 * 1024

/**
 * What became of a copy. [FAILED]: the source could not be read. [NOT_WRITTEN]: ours could not be written, as on a
 * full disk.
 */
enum class Copied { WHOLE, TOO_LARGE, FAILED, NOT_WRITTEN }

/** Where the files for sending are, apart from the folder of downloads, which removes what it does not know. */
fun sendFolder(context: Context): File = File(context.filesDir, FOLDER).apply { mkdirs() }

/**
 * The private files of messages on their way: what was attached, and the encoded message. Names are random and
 * hold nothing of a message. A file is complete or absent, and on the disk when its write returns.
 *
 * A name is in the making from [newName] until [made], so that no clearing up removes a file that nothing names
 * yet. One for the process.
 */
@Suppress("TooManyFunctions") // One for each thing done with a file.
open class SendFiles(
    private val folder: File,
) {
    private val making = ConcurrentHashMap.newKeySet<String>()

    fun newName(prefix: String): String = (prefix + UUID.randomUUID()).also { making.add(it) }

    fun made(name: String) {
        making.remove(name)
    }

    /** The names in the making, and of what is written of them so far. */
    fun inMaking(): Set<String> = making.flatMap { listOf(it, it + PART_WRITTEN) }.toSet()

    fun file(name: String) = File(folder, name)

    /** Asked of the one file: a folder that cannot be listed says nothing of it. */
    fun has(name: String) = file(name).exists()

    open fun size(name: String): Long = file(name).length()

    /** Null when there is none or it cannot be read. */
    open fun read(name: String): ByteArray? =
        try {
            file(name).takeIf { it.isFile }?.readBytes()
        } catch (ignored: IOException) {
            null
        }

    open fun write(
        name: String,
        bytes: ByteArray,
    ): Boolean = copy(name, bytes.inputStream(), Long.MAX_VALUE) == Copied.WHOLE

    /** Writes [from] to its end, 64 KB at a time, and gives up past [limit] bytes. */
    open fun copy(
        name: String,
        from: InputStream,
        limit: Long,
    ): Copied {
        val written = file(name + PART_WRITTEN)
        val end =
            try {
                folder.mkdirs()
                output(written).use { out ->
                    val end = pour(from, out, limit)
                    if (end == Copied.WHOLE) out.fd.sync()
                    end
                }
            } catch (ignored: IOException) {
                Copied.NOT_WRITTEN
            }
        val isThere = end == Copied.WHOLE && written.renameTo(file(name))
        if (!isThere) written.delete()
        return if (end == Copied.WHOLE && !isThere) Copied.NOT_WRITTEN else end
    }

    internal open fun output(file: File): FileOutputStream = FileOutputStream(file)

    @Suppress("ReturnCount") // One for each way of not being whole.
    private fun pour(
        from: InputStream,
        out: FileOutputStream,
        limit: Long,
    ): Copied {
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        var read = next(from, buffer) ?: return Copied.FAILED
        while (read >= 0) {
            total += read
            if (total > limit) return Copied.TOO_LARGE
            out.write(buffer, 0, read)
            read = next(from, buffer) ?: return Copied.FAILED
        }
        return Copied.WHOLE
    }

    private fun next(
        from: InputStream,
        buffer: ByteArray,
    ): Int? =
        try {
            from.read(buffer)
        } catch (ignored: IOException) {
            null
        }

    /** True when there is none afterwards. */
    open fun delete(name: String): Boolean = file(name).let { it.delete() || !it.exists() }

    open fun names(): List<String> = folder.list().orEmpty().toList()
}
