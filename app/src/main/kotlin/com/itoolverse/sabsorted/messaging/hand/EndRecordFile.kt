package com.itoolverse.sabsorted.messaging.hand

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** One end of the process by the app's own handler. It holds nothing about a message. */
class End(
    val atMs: Long,
    val elapsedMs: Long,
    val kind: String,
    val step: String,
    val appVersion: Long,
    val bootCount: Int,
)

/**
 * The last ends, and whether the person has been told, in one small text file of a fixed size. It is replaced
 * whole, or written over where it is when the disk has no room for a new one, and read without a lock. Only whole
 * lines count, and a file that cannot be understood counts as none.
 */
class EndRecordFile(
    private val folder: File,
) {
    private class Record(
        val told: Boolean,
        val ends: List<End>,
    )

    private val file = File(folder, "ends")

    fun ends(): List<End> = read().ends

    /** Makes the file while there is room for it. Safe to repeat. */
    fun prepare() {
        synchronized(lock) {
            // Without it an end is still noted, as long as the disk has room then.
            if (file.length() != SIZE.toLong()) runCatching { write(read()) }
        }
    }

    /** Throws if it cannot be written. */
    fun add(end: End) {
        synchronized(lock) { write(Record(told = false, ends = (read().ends + end).takeLast(KEPT))) }
    }

    /** True once after an end was added. */
    fun takeNotice(): Boolean =
        synchronized(lock) {
            val record = read()
            val untold = !record.told && record.ends.isNotEmpty()
            // If the mark cannot be written, the person is told again another time.
            if (untold) runCatching { write(Record(told = true, ends = record.ends)) }
            untold
        }

    fun clear() {
        synchronized(lock) {
            // Written over, so that the room stays taken. Removed if even that fails.
            runCatching { write(Record(told = true, ends = emptyList())) }.onFailure { file.delete() }
        }
    }

    private fun read(): Record =
        runCatching {
            // What follows the last line end is padding, or a line that was not finished.
            val lines =
                file
                    .readText()
                    .substringBefore(PADDING)
                    .split('\n')
                    .dropLast(1)
            require(lines.first() == TOLD || lines.first() == UNTOLD)
            Record(told = lines.first() == TOLD, ends = lines.drop(1).map(::parse))
        }.getOrDefault(Record(told = true, ends = emptyList()))

    private fun parse(line: String): End {
        val fields = line.split(SEPARATOR)
        require(fields.size == FIELDS)
        val (atMs, elapsedMs, appVersion) = fields.take(LONGS).map(String::toLong)
        val (bootCount, step, kind) = fields.drop(LONGS)
        return End(atMs, elapsedMs, kind, step, appVersion, bootCount.toInt())
    }

    /** The newest ends that fit, padded to the size of the file. */
    private fun encode(record: Record): ByteArray {
        val head = if (record.told) TOLD else UNTOLD
        var ends = record.ends
        var text: ByteArray
        do {
            val lines =
                ends.map {
                    listOf(it.atMs, it.elapsedMs, it.appVersion, it.bootCount, it.step, it.kind)
                        .joinToString(SEPARATOR)
                }
            text =
                (listOf(head) + lines)
                    .joinToString("") { "$it\n" }
                    .toByteArray()
            ends = ends.drop(1)
        } while (text.size > SIZE)
        return text.copyOf(SIZE)
    }

    private fun write(record: Record) {
        val bytes = encode(record)
        folder.mkdirs()
        val next = File(folder, "ends.next")
        val replaced =
            runCatching {
                next.writeBytes(bytes)
                next.renameTo(file)
            }.getOrDefault(false)
        if (replaced) return
        // What was begun of the new file only takes up room.
        next.delete()
        writeInPlace(bytes)
    }

    private fun writeInPlace(bytes: ByteArray) {
        if (file.length() < bytes.size) throw IOException("The record of ends could not be written")
        RandomAccessFile(file, "rw").use {
            // Emptied first, so that a write cut short never joins new lines to old ones.
            it.write(ByteArray(bytes.size))
            it.seek(0)
            it.write(bytes)
        }
    }

    internal companion object {
        /** One for the process: every instance writes the same files. */
        val lock = Any()

        private const val SIZE = 4_096
        private const val KEPT = 20
        private const val LONGS = 3
        private const val FIELDS = 6
        private const val PADDING = '\u0000'
        private const val TOLD = "told"
        private const val UNTOLD = "untold"
        private const val SEPARATOR = "\t"
    }
}
