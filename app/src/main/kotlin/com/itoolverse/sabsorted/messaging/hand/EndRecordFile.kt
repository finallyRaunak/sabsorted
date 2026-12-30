package com.itoolverse.sabsorted.messaging.hand

import java.io.File
import java.io.IOException

/** One end of the process by the app's own handler. It holds nothing about a message. */
class End(
    val atMs: Long,
    val elapsedMs: Long,
    val kind: String,
    val step: String,
    val appVersion: Long,
)

/**
 * The last ends, and whether the person has been told, in one small text file. It is replaced whole, so it is
 * read without a lock. A file that cannot be understood counts as none.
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

    /** Throws if it cannot be written. */
    @Synchronized
    fun add(end: End) = write(Record(told = false, ends = (read().ends + end).takeLast(KEPT)))

    /** True once after an end was added. */
    @Synchronized
    fun takeNotice(): Boolean {
        val record = read()
        if (record.told || record.ends.isEmpty()) return false
        // If the mark cannot be written, the person is told again another time.
        runCatching { write(Record(told = true, ends = record.ends)) }
        return true
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun read(): Record =
        runCatching {
            val lines = file.readText().split('\n')
            // Every line is ended, so anything after the last one is a half-written line.
            require(lines.last().isEmpty() && (lines.first() == TOLD || lines.first() == UNTOLD))
            Record(told = lines.first() == TOLD, ends = lines.subList(1, lines.size - 1).map(::parse))
        }.getOrDefault(Record(told = true, ends = emptyList()))

    private fun parse(line: String): End {
        val fields = line.split(SEPARATOR)
        require(fields.size == FIELDS)
        val (atMs, elapsedMs, appVersion) = fields.take(NUMBERS).map(String::toLong)
        return End(atMs, elapsedMs, kind = fields[NUMBERS + 1], step = fields[NUMBERS], appVersion = appVersion)
    }

    private fun write(record: Record) {
        val text =
            buildString {
                append(if (record.told) TOLD else UNTOLD).append('\n')
                record.ends.forEach {
                    val fields = listOf(it.atMs, it.elapsedMs, it.appVersion, it.step, it.kind)
                    append(fields.joinToString(SEPARATOR)).append('\n')
                }
            }
        folder.mkdirs()
        val next = File(folder, "ends.next")
        next.writeText(text)
        if (!next.renameTo(file)) throw IOException("The record of ends could not be replaced")
    }

    private companion object {
        const val KEPT = 20
        const val NUMBERS = 3
        const val FIELDS = 5
        const val TOLD = "told"
        const val UNTOLD = "untold"
        const val SEPARATOR = "\t"
    }
}
