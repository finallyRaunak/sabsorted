package com.itoolverse.sabsorted.backup.xml

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

private const val PREFIX = "xml-part-"
private const val SUFFIX = ".tmp"

/** The temporary file could not be used. The picture message is not at fault. */
internal class ScratchFailed : RuntimeException()

/** Writing more would take room that must stay free for messages that arrive. */
internal class ScratchFull : RuntimeException()

/** Decoded attachments of the one message in hand, so that they are not held in memory. */
internal class Scratch(
    private val folder: File,
    private val room: (Long) -> Boolean,
) : Closeable {
    private var file: File? = null
    private var data: RandomAccessFile? = null

    var length = 0L
        private set

    /** Forgets what is held and gives its room back: the next message starts at the beginning. */
    fun clear() = rewind(0)

    /** Gives up what was written after [to], so that a part that is not kept takes no room. */
    fun rewind(to: Long) {
        length = to
        io { data?.setLength(to) }
    }

    fun append(
        bytes: ByteArray,
        count: Int,
    ) = io {
        if (!room(count.toLong())) throw ScratchFull()
        val to = data ?: create()
        to.seek(length)
        to.write(bytes, 0, count)
        length += count
    }

    fun read(
        offset: Long,
        size: Int,
    ): ByteArray =
        io {
            val from = data ?: throw ScratchFailed()
            ByteArray(size).also {
                from.seek(offset)
                from.readFully(it)
            }
        }

    private fun create(): RandomAccessFile {
        val made = File.createTempFile(PREFIX, SUFFIX, folder)
        file = made
        return RandomAccessFile(made, "rw").also { data = it }
    }

    private inline fun <T> io(work: () -> T): T =
        try {
            work()
        } catch (_: IOException) {
            throw ScratchFailed()
        }

    override fun close() {
        try {
            data?.close()
        } finally {
            file?.delete()
            data = null
            file = null
        }
    }

    companion object {
        /** Removes what a process that ended left behind. Only for a start, when no reading runs. */
        fun clear(folder: File) {
            folder.listFiles { _, name -> name.startsWith(PREFIX) && name.endsWith(SUFFIX) }?.forEach { it.delete() }
        }
    }
}
