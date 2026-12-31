// A file made in advance, so that keeping a message in it needs no new space (DATA-19).

package com.itoolverse.sabsorted.messaging.receive

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest

private const val SIZE = 256 * 1024
private const val PLACE = 4 * 1024
private const val MAGIC = 0x53414252
private const val DIGEST = 32
private const val FLAGS_AT = Int.SIZE_BYTES
private const val HEADER = Int.SIZE_BYTES + 1 + Int.SIZE_BYTES + DIGEST

private fun placesFor(bytes: Int) = (bytes + PLACE - 1) / PLACE

private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

/** One message of the reserve. [flags] can be changed without writing the rest again. */
internal class ReserveEntry(
    val id: String,
    val flags: Int,
    val payload: ByteArray,
    val place: Int,
    val places: Int,
)

/**
 * Cut into places of 4 KB. A message takes as many in a row as it needs: a mark, its flags, its length and its
 * checksum, then its bytes. One that was half written has a wrong checksum and counts as free. The flags stay
 * outside the checksum, so that setting one is one byte written over another.
 *
 * [prepare] is never called while a message is being received.
 */
@Suppress("TooManyFunctions") // What is done with the one file.
class ReserveFile(
    private val path: File,
    private val size: Int = SIZE,
    private val read: (File) -> ByteArray = File::readBytes,
) {
    /** Writes real zeros up to the full size, so that the space is taken. Never clears what is there. */
    fun prepare(): Boolean =
        synchronized(lock) {
            runCatching {
                val missing = size - path.length()
                if (missing > 0) {
                    path.parentFile?.mkdirs()
                    FileOutputStream(path, true).use {
                        it.write(ByteArray(missing.toInt()))
                        it.fd.sync()
                    }
                }
            }.isSuccess
        }

    /** False when the file is not made, has no room, or what was written does not read back. */
    internal fun put(
        id: String,
        payload: ByteArray,
    ): Boolean =
        synchronized(lock) {
            runCatching {
                val name = id.toByteArray()
                val body = ByteBuffer.allocate(1 + name.size + payload.size)
                body.put(name.size.toByte()).put(name).put(payload)
                val bytes = ByteBuffer.allocate(HEADER + body.capacity())
                bytes
                    .putInt(MAGIC)
                    .put(0)
                    .putInt(body.capacity())
                    .put(digest(body.array()))
                    .put(body.array())
                val start = freeRun(placesFor(bytes.capacity())) ?: return false
                write(start.toLong() * PLACE, bytes.array())
                entries().any { it.place == start && it.id == id && it.payload.contentEquals(payload) }
            }.getOrDefault(false)
        }

    /** Every whole message, none when the file cannot be read. */
    internal fun entries(): List<ReserveEntry> =
        synchronized(lock) { runCatching { readEntries() }.getOrDefault(emptyList()) }

    /** False when what is in the reserve is not known. */
    internal fun isReadable(): Boolean = synchronized(lock) { runCatching { readEntries() }.isSuccess }

    // Throws when the file cannot be read: what is in it is then not known, and nothing may be written over it.
    private fun readEntries(): List<ReserveEntry> {
        if (!path.exists()) return emptyList()
        val all = read(path)
        val found = mutableListOf<ReserveEntry>()
        var place = 0
        while (place * PLACE < all.size) {
            val entry = entryAt(all, place)
            entry?.let(found::add)
            place += entry?.places ?: 1
        }
        return found
    }

    internal fun setFlag(
        id: String,
        flag: Int,
        on: Boolean,
    ): Boolean =
        synchronized(lock) {
            runCatching {
                val entry = readEntries().firstOrNull { it.id == id } ?: return false
                val flags = if (on) entry.flags or flag else entry.flags and flag.inv()
                write(entry.place.toLong() * PLACE + FLAGS_AT, byteArrayOf(flags.toByte()))
            }.isSuccess
        }

    /** True when no message with this id is left. */
    internal fun free(id: String): Boolean =
        synchronized(lock) {
            runCatching {
                readEntries().filter { it.id == id }.forEach {
                    val start = it.place.toLong() * PLACE
                    // The mark goes first: without it the rest is never read.
                    write(start, ByteArray(Int.SIZE_BYTES))
                    write(start, ByteArray(it.places * PLACE))
                }
            }.isSuccess
        }

    /** Null unless a whole message starts at [place]. */
    private fun entryAt(
        all: ByteArray,
        place: Int,
    ): ReserveEntry? {
        val offset = place * PLACE
        val buffer = ByteBuffer.wrap(all, offset, all.size - offset)
        val isMarked = buffer.remaining() >= HEADER && buffer.getInt() == MAGIC
        return if (isMarked) entryIn(buffer, place) else null
    }

    private fun entryIn(
        buffer: ByteBuffer,
        place: Int,
    ): ReserveEntry? {
        val flags = buffer.get().toInt()
        val length = buffer.getInt()
        val expected = ByteArray(DIGEST).also { buffer.get(it) }
        val body = if (length in 1..buffer.remaining()) ByteArray(length).also { buffer.get(it) } else null
        return body?.takeIf { digest(it).contentEquals(expected) }?.let {
            val nameLength = it[0].toInt()
            ReserveEntry(
                id = String(it, 1, nameLength),
                flags = flags,
                payload = it.copyOfRange(1 + nameLength, it.size),
                place = place,
                places = placesFor(HEADER + length),
            )
        }
    }

    private fun freeRun(needed: Int): Int? {
        val taken = readEntries().flatMap { it.place until it.place + it.places }.toSet()
        val count = (path.length() / PLACE).toInt()
        return (0..count - needed).firstOrNull { start -> (start until start + needed).none { it in taken } }
    }

    private fun write(
        at: Long,
        bytes: ByteArray,
    ) {
        RandomAccessFile(path, "rw").use {
            it.seek(at)
            it.write(bytes)
            it.fd.sync()
        }
    }

    private companion object {
        /** One for the process: a message may be put in while another is taken out. */
        val lock = Any()
    }
}
