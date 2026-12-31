package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.send.FailedNote.State
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What [ResultBook] tells of the sends Android has. */
interface SendWatch {
    /** [sendId] was handed over. Under the send lock. */
    suspend fun watch(sendId: Long)

    /** Every send that is on its way, before results are worked into their states. Under the send lock. */
    suspend fun watchSending()

    /** After states changed and were committed, without the send lock. */
    suspend fun look()

    object None : SendWatch {
        override suspend fun watch(sendId: Long) = Unit

        override suspend fun watchSending() = Unit

        override suspend fun look() = Unit
    }
}

/** A send in one of these is not at its end, or ended badly. */
private val WAITED_FOR = listOf(SendState.SENDING, SendState.UNKNOWN, SendState.FAILED)

/** Up to this many failures are told one by one; more are counted in one alert. */
private const val MOST_APART = 3

/** Failures told within this of each other are counted together. */
private const val TOGETHER_MS = 600_000L

/**
 * Posts "not sent" for a send that Android had and that failed afterwards, once for each send and attempt, also
 * over an end of the process: a small file in the app's private storage, of ids and times only, notes what is
 * watched and what was told. A failure is noted as told after its alert was handed over, so that an end in
 * between posts the same alert again. Nothing is told of a send that may have gone, or whose chat is on screen.
 * The alert goes when the send is tried again, given back or deleted: [look] is to be called after those.
 */
@Suppress("LongParameterList") // Each is one thing from outside.
class FailedSends(
    databases: DatabaseAccess,
    private val alerts: MessageAlerts,
    folder: File,
    private val files: SafeFiles = SafeFiles(),
    private val isChatOnScreen: (chatKey: String) -> Boolean = { false },
    private val clock: () -> Long,
) : SendWatch {
    private val records = SendRecords(databases)
    private val notes = FailedNotes(folder, files, clock)
    private val order = Mutex()

    /** Told in this process, noted before the alert is built. */
    private val sure: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var counted = 0

    private class Failure(
        val note: FailedNote,
        val chatKey: String,
    )

    /** What was found; a send that is not there is not the same as a database that cannot be read. */
    private class Found(
        val send: SendRow?,
    )

    override suspend fun watch(sendId: Long) {
        val send = records.send(sendId) ?: return
        order.withLock { watch(send) }
    }

    override suspend fun watchSending() {
        val sending = records.read { it.sending() }.orEmpty()
        if (sending.isNotEmpty()) order.withLock { sending.forEach { watch(it) } }
    }

    override suspend fun look() {
        order.withLock {
            val before = notes.read() ?: return
            val kept = ArrayList<FailedNote>()
            val failed = ArrayList<Failure>()
            var isCountedGone = false
            before.forEach { note ->
                val found = records.read { Found(it.send(note.id)) }
                val send = found?.send
                when {
                    found == null -> {
                        kept += note
                    }

                    // Gone, back in the draft, or sent after all.
                    send == null || send.state !in WAITED_FOR -> {
                        takeAway(note)
                        isCountedGone = isCountedGone || note.state == State.COUNTED
                    }

                    note.state == State.WATCHED && send.state == SendState.FAILED -> {
                        failed += Failure(note.copy(attempt = send.attempt), send.chatKey)
                    }

                    else -> {
                        kept += note
                    }
                }
            }
            val all = kept + tell(failed, kept)
            if (isCountedGone && all.none { it.state == State.COUNTED }) removeCounting()
            if (all != before) notes.write(all)
        }
    }

    /** How many sends the counting alert stands for. */
    fun count(): Int = counted.takeIf { it > 0 } ?: notes.read().orEmpty().count { it.state == State.COUNTED }

    /** Whether the alert [key] may say "Not sent": it was posted for a send that failed. */
    fun isSendSure(key: AlertKey.Problem): Boolean =
        key.kind == ProblemKind.UNSENT &&
            (key.id in sure || notes.read().orEmpty().any { it.id == key.id && it.state != State.WATCHED })

    // Another attempt takes away what was said of the last.
    private fun watch(send: SendRow) {
        val all = notes.read() ?: return
        val old = all.firstOrNull { it.id == send.id }
        if (old?.attempt == send.attempt) return
        val others = all - listOfNotNull(old).toSet()
        if (old != null) {
            takeAway(old)
            if (old.state == State.COUNTED && others.none { it.state == State.COUNTED }) removeCounting()
        }
        notes.write(others + FailedNote(send.id, send.attempt, State.WATCHED, clock()))
    }

    // The notes of [failed] as they are once the person is told.
    private fun tell(
        failed: List<Failure>,
        kept: MutableList<FailedNote>,
    ): List<FailedNote> {
        val now = clock()
        val (quiet, loud) = failed.partition { quietly(false) { isChatOnScreen(it.chatKey) } }
        val done = quiet.map { it.note.copy(state = State.QUIET, atMs = now) }
        if (loud.isEmpty()) return done
        val recent = kept.filter { it.state.isTold && now - it.atMs < TOGETHER_MS }
        val isCounting = recent.any { it.state == State.COUNTED }
        return done +
            if (!isCounting && recent.size + loud.size <= MOST_APART) {
                loud.map { tellAlone(it, now) }
            } else {
                recent.filter { it.state == State.ALONE }.forEach { note ->
                    takeAway(note)
                    kept[kept.indexOf(note)] = note.copy(state = State.COUNTED)
                }
                val added = loud.map { it.note.copy(state = State.COUNTED, atMs = now) }
                sure += added.map { it.id }
                counted = added.size + kept.count { it.state == State.COUNTED }
                quietly(Unit) { alerts.problem(AlertKey.Problem(ProblemKind.UNSENT_MANY), null) }
                added
            }
    }

    private fun tellAlone(
        failure: Failure,
        now: Long,
    ): FailedNote {
        sure += failure.note.id
        quietly(Unit) { alerts.problem(alone(failure.note.id), failure.chatKey) }
        return failure.note.copy(state = State.ALONE, atMs = now)
    }

    private fun takeAway(note: FailedNote) {
        if (note.state == State.ALONE) quietly(Unit) { alerts.remove(alone(note.id)) }
    }

    private fun removeCounting() {
        counted = 0
        quietly(Unit) { alerts.remove(AlertKey.Problem(ProblemKind.UNSENT_MANY)) }
    }
}

private fun alone(id: Long) = AlertKey.Problem(ProblemKind.UNSENT, id)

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
