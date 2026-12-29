// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.content.Context
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * The event log: one line per record, forced to disk before [add] returns, so that a record
 * outlives a kill that follows it. It takes no text, so no message content can reach it.
 *
 * A line ends with ";". A line cut short by a kill lacks it and is skipped.
 */
class LabLog(
    private val file: File,
    private val elapsedNanos: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val pid: () -> Int = Process::myPid,
) {
    fun add(
        area: LabArea,
        step: LabStep,
        id: Long = 0,
        value: Long = 0,
    ) {
        synchronized(lock) {
            file.parentFile?.mkdirs()
            // A torn line is closed first, so that it does not swallow this one.
            val start = if (endsMidLine()) "\n" else ""
            val time = "${elapsedNanos()},${System.currentTimeMillis()}"
            val line = "$time,${pid()},${area.name},${step.name},$id,$value;\n"
            FileOutputStream(file, true).use {
                it.write((start + line).toByteArray())
                it.fd.sync()
            }
        }
    }

    /** The records, oldest first. */
    fun read(): List<LabRecord> =
        synchronized(lock) {
            val text = if (file.exists()) file.readText() else ""
            // What follows the last line break was never finished.
            text.split('\n').dropLast(1).mapNotNull(::parse)
        }

    fun clear() {
        synchronized(lock) { file.delete() }
    }

    private fun endsMidLine(): Boolean {
        if (file.length() == 0L) return false
        return RandomAccessFile(file, "r").use {
            it.seek(it.length() - 1)
            it.read() != '\n'.code
        }
    }

    private fun parse(line: String): LabRecord? {
        val fields = LINE.matchEntire(line)?.destructured?.toList() ?: return null
        // Null for a name or a number that does not exist.
        return runCatching {
            val (id, value) = fields.takeLast(2).map(String::toLong)
            LabRecord(
                elapsedNanos = fields[0].toLong(),
                wallMillis = fields[1].toLong(),
                pid = fields[2].toInt(),
                area = LabArea.valueOf(fields[PART_AREA]),
                step = LabStep.valueOf(fields[PART_STEP]),
                id = id,
                value = value,
            )
        }.getOrNull()
    }

    private companion object {
        val LINE = Regex("""(\d+),(\d+),(\d+),([A-Z_]+),([A-Z_]+),(-?\d+),(-?\d+);""")
        const val PART_AREA = 3
        const val PART_STEP = 4
        val lock = Any()
    }
}

internal const val EVENTS_FILE = "events.csv"

internal fun labDirectory(context: Context) = File(context.filesDir, "lab")

fun labLog(context: Context): LabLog = LabLog(File(labDirectory(context), EVENTS_FILE))
