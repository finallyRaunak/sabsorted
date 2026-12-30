package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File

private const val WINDOW_MS = 24 * 60 * 60 * 1_000L

/**
 * The alert floor in a file of its own. A floor that is missing or cannot be read is written as the start of the
 * 24 hours a missed alert counts for, never as a message's time, which could silence one saved and not alerted.
 */
class FileAlertFloor(
    private val path: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val files: SafeFiles = SafeFiles(),
) : AlertFloor {
    override fun now(): Long? = runCatching { path.readText().toLong() }.getOrNull()

    override fun startAt(ms: Long) {
        synchronized(lock) {
            // One that is there and cannot be read is lost, not missing, and is never started again.
            runCatching { if (!path.exists()) write(ms) }
        }
    }

    override fun lowerTo(ms: Long) {
        synchronized(lock) {
            runCatching {
                val known = now()
                val next = minOf(ms, known ?: (clock() - WINDOW_MS))
                if (next != known) write(next)
            }
        }
    }

    private fun write(ms: Long) {
        path.parentFile?.mkdirs()
        files.replace(path, ms.toString())
    }

    private companion object {
        val lock = Any()
    }
}
