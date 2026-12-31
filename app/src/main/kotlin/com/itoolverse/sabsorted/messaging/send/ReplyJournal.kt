package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File

private const val FILE = "quick_replies"

/** After this a note is of a request that Android will not give again. */
private const val KEPT_MS = 3_600_000L

/**
 * A note of each quick reply that is being worked on, in the app's private storage: a keyed print of it and the
 * date it is saved with. A request given again after its process ended finds by it what was saved. It holds no
 * text and no number. Nothing here throws; without a note the reply is kept a second time, and never sent.
 */
class ReplyJournal(
    folder: File,
    private val notes: DraftNotes,
    private val files: SafeFiles = SafeFiles(),
    private val clock: () -> Long,
) {
    private val file = File(folder, FILE)

    internal fun begin(
        what: String,
        dateMs: Long,
    ) {
        val print = notes.hash(what) ?: return
        write(read() + (print to dateMs))
    }

    /** The date of the last note of [what] that was not finished, or null. */
    internal fun dateOf(what: String): Long? {
        val print = notes.hash(what) ?: return null
        return read().lastOrNull { it.first == print }?.second
    }

    internal fun done(what: String) {
        val print = notes.hash(what) ?: return
        val all = read()
        if (all.any { it.first == print }) write(all.filterNot { it.first == print })
    }

    private fun read(): List<Pair<String, Long>> =
        runCatching {
            val oldest = clock() - KEPT_MS
            file
                .takeIf { it.exists() }
                ?.readLines()
                .orEmpty()
                .mapNotNull { line ->
                    val date = line.substringAfter(' ', "").toLongOrNull()
                    date?.takeIf { it >= oldest }?.let { line.substringBefore(' ') to it }
                }
        }.getOrDefault(emptyList())

    private fun write(all: List<Pair<String, Long>>) {
        runCatching { files.replace(file, all.joinToString("") { "${it.first} ${it.second}\n" }) }
    }
}
