package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File

private const val FILE = "quick_replies"

/** After this a note is of a request that Android will not give again. */
private const val KEPT_MS = 3_600_000L

/**
 * A note of each quick reply that is being worked on, in the app's private storage: a keyed print of it and the
 * date it is saved with. A request given again after its process ended finds by it what was saved. It holds no
 * text and no number. Nothing here throws. Where a note cannot be written or removed, no note is kept at all:
 * without one a reply is kept and told, and never sent, while an old one could stand for a later reply.
 */
class ReplyJournal(
    folder: File,
    private val notes: DraftNotes,
    private val files: SafeFiles = SafeFiles(),
    name: String = FILE,
    private val keptMs: Long = KEPT_MS,
    private val clock: () -> Long,
) {
    private val file = File(folder, name)

    /** Takes the place of an older note of [what]. */
    @Synchronized
    internal fun begin(
        what: String,
        dateMs: Long,
    ) {
        val print = notes.hash(what)
        if (print == null) drop() else write(read().orEmpty().filterNot { it.first == print } + (print to dateMs))
    }

    /** The date of the note of [what] that was not finished, or null. */
    @Synchronized
    internal fun dateOf(what: String): Long? {
        val print = notes.hash(what) ?: return null
        return read()?.lastOrNull { it.first == print }?.second
    }

    /** The dates of all the notes there are. */
    @Synchronized
    internal fun unfinished(): List<Long> = read().orEmpty().map { it.second }

    @Synchronized
    internal fun forget(dateMs: Long) {
        val all = read()
        if (all == null) drop() else write(all.filterNot { it.second == dateMs })
    }

    @Synchronized
    internal fun done(what: String) {
        val print = notes.hash(what)
        val all = read()
        if (print == null || all == null) {
            drop()
        } else if (all.any { it.first == print }) {
            write(all.filterNot { it.first == print })
        }
    }

    // Null where the file cannot be read, or holds what is no note.
    private fun read(): List<Pair<String, Long>>? =
        attempt {
            val oldest = clock() - keptMs
            file
                .takeIf { it.exists() }
                ?.readLines()
                .orEmpty()
                .map { it.substringBefore(' ') to it.substringAfter(' ').toLong() }
                .filter { it.second >= oldest }
        }

    private fun write(all: List<Pair<String, Long>>) {
        attempt { files.replace(file, all.joinToString("") { "${it.first} ${it.second}\n" }) } ?: drop()
    }

    private fun drop() {
        attempt { file.delete() }
    }

    // Not runCatching: an Error ends the process, and nothing more is to be done in it.
    private fun <T> attempt(work: () -> T): T? =
        try {
            work()
        } catch (
            @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception, // Never logged.
        ) {
            null
        }
}
