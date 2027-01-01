package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File

private const val FILE = "quick_replies"

/** After this a note is of a request that Android will not give again. */
private const val KEPT_MS = 3_600_000L

/**
 * A note of each quick reply that is being worked on, in the app's private storage: a keyed print of it and the
 * stamp it is saved under. A request given again after its process ended finds by it what was saved. It holds no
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
        stamp: ReplyStamp,
    ) {
        val print = notes.hash(what)
        if (print == null) drop() else write(recent().orEmpty().filterNot { it.first == print } + (print to stamp))
    }

    /**
     * The stamp of the note of [what] that was not finished, or null. [isOld]: also one over the age at which
     * notes are let go, which is still in the file.
     */
    @Synchronized
    internal fun stampOf(
        what: String,
        isOld: Boolean = false,
    ): ReplyStamp? {
        val print = notes.hash(what) ?: return null
        val all = if (isOld) read() else recent()
        return all?.lastOrNull { it.first == print }?.second
    }

    @Synchronized
    internal fun done(what: String) {
        val print = notes.hash(what)
        val all = read()
        if (print == null || all == null) {
            drop()
        } else if (all.any { it.first == print }) {
            // Also an old one: a request given again would find it.
            write(recent().orEmpty().filterNot { it.first == print })
        }
    }

    // The notes that still count by their age.
    private fun recent(): List<Pair<String, ReplyStamp>>? {
        val oldest = clock() - keptMs
        return read()?.filter { it.second.dateMs >= oldest }
    }

    // Null where the file cannot be read, or holds what is no note.
    private fun read(): List<Pair<String, ReplyStamp>>? =
        attempt {
            file
                .takeIf { it.exists() }
                ?.readLines()
                .orEmpty()
                .map(::noteOf)
        }

    private fun noteOf(line: String): Pair<String, ReplyStamp> {
        val field = line.split(' ')
        val date = field[1].toLong()
        return field[0] to (field.getOrNull(2)?.let { ReplyStamp(date, it.toLong()) } ?: stampWithoutId(date, line))
    }

    private fun write(all: List<Pair<String, ReplyStamp>>) {
        val lines = all.joinToString("") { "${it.first} ${it.second.dateMs} ${it.second.id}\n" }
        attempt { files.replace(file, lines) } ?: drop()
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
