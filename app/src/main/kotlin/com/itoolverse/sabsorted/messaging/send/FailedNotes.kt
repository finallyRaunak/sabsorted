package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import java.io.File

private const val FILE = "failed_sends"

/** A note older than this is of a send nobody waits for. */
private const val KEPT_MS = 7 * 86_400_000L

/** One send as [FailedSends] notes it: ids and times only. */
internal data class FailedNote(
    val id: Long,
    val attempt: Int,
    val state: State,
    val atMs: Long,
) {
    /** WATCHED: on its way, or its end not told. QUIET: its chat was on screen. ALONE, COUNTED: told. */
    enum class State(
        val isTold: Boolean = false,
    ) {
        WATCHED,
        QUIET,
        ALONE(isTold = true),
        COUNTED(isTold = true),
    }
}

/** The notes, in a small file of the app's private storage. */
internal class FailedNotes(
    folder: File,
    private val files: SafeFiles,
    private val clock: () -> Long,
) {
    private val file = File(folder, FILE)

    /** What could not be written yet: it stands for the file until it is. */
    private var unwritten: List<FailedNote>? = null

    val isBehind get() = unwritten != null

    /** Null where the file cannot be read: nothing is then written over it. */
    fun read(): List<FailedNote>? =
        unwritten ?: quietly(null) {
            val oldest = clock() - KEPT_MS
            file
                .takeIf { it.exists() }
                ?.readLines()
                .orEmpty()
                .mapNotNull(::noteOf)
                .filter { it.atMs >= oldest }
        }

    fun write(notes: List<FailedNote>) {
        val text = notes.joinToString("") { "${it.id} ${it.attempt} ${it.state} ${it.atMs}\n" }
        val isWritten = quietly(false) { files.replace(file, text).let { true } }
        unwritten = if (isWritten) null else notes
    }

    @Suppress("MagicNumber") // The places of write.
    private fun noteOf(line: String) =
        quietly(null) {
            val field = line.split(' ')
            FailedNote(field[0].toLong(), field[1].toInt(), FailedNote.State.valueOf(field[2]), field[3].toLong())
        }
}

internal fun alone(id: Long) = AlertKey.Problem(ProblemKind.UNSENT, id)

internal fun MessageAlerts.removeAlone(id: Long) {
    quietly(Unit) { remove(alone(id)) }
}

// Every alert of one send. Whatever its note says: a process may have ended before it noted what it posted.
internal fun MessageAlerts.takeAway(id: Long) {
    removeAlone(id)
    quietly(Unit) { remove(AlertKey.Problem(ProblemKind.CHOOSE_SIM, id)) }
}

internal fun MessageAlerts.removeCounting() {
    quietly(Unit) { remove(AlertKey.Problem(ProblemKind.UNSENT_MANY)) }
}

// Not runCatching: an Error ends the process, and nothing more is to be done in it.
internal fun <T> quietly(
    otherwise: T,
    work: () -> T,
): T =
    try {
        work()
    } catch (
        @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception, // Never logged.
    ) {
        otherwise
    }
