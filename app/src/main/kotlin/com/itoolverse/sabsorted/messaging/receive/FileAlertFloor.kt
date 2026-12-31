package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File

private const val MOST_UNCHECKED = 100
private const val SECOND_MS = 1_000L
private const val WINDOW_MS = 24 * 60 * 60 * SECOND_MS

/**
 * The alert floor in a file of its own, with a second file beside it that says there has been one. The first floor
 * of all, written for a message, is that message's arrival: before it the app saved none. A floor that was there
 * and is gone, or cannot be read, is written as the start of the 24 hours a missed alert counts for, never as a
 * message's time, which could silence one saved and not alerted.
 */
class FileAlertFloor(
    private val path: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val files: SafeFiles = SafeFiles(),
) : AlertFloor {
    private val mark = File(path.path + ".held")
    private val unchecked = File(path.path + ".unchecked")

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
                val isFirst = !path.exists() && !mark.exists()
                // Cut to the second, as the date of a picture message is kept.
                val next =
                    if (isFirst) {
                        Math.floorDiv(ms, SECOND_MS) * SECOND_MS
                    } else {
                        minOf(ms, known ?: (clock() - WINDOW_MS))
                    }
                if (next != known) write(next)
            }
        }
    }

    // Arrival times alone: no two messages have the same one.
    override fun noteUnchecked(arrivedAtMs: Long) {
        synchronized(lock) {
            runCatching {
                path.parentFile?.mkdirs()
                val kept = (uncheckedTimes() + arrivedAtMs).takeLast(MOST_UNCHECKED)
                files.replace(unchecked, kept.joinToString("\n"))
            }
        }
    }

    override fun isUnchecked(arrivedAtMs: Long) = arrivedAtMs in uncheckedTimes()

    private fun uncheckedTimes() =
        runCatching { unchecked.readLines().mapNotNull(String::toLongOrNull) }.getOrDefault(emptyList())

    private fun write(ms: Long) {
        path.parentFile?.mkdirs()
        // First: a mark with no floor costs one alert too many, a floor with no mark could cost one. A mark that
        // cannot be written does not stop the floor, which alone keeps a saved message from being passed over.
        runCatching { if (!mark.exists()) files.replace(mark, "") }
        files.replace(path, ms.toString())
    }

    private companion object {
        val lock = Any()
    }
}
