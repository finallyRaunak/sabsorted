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

    /** Before another try of [sendId]: nothing said of the last one holds for it. */
    fun retrying(sendId: Long)

    /** After states changed and were committed, without the send lock. */
    suspend fun look()

    object None : SendWatch {
        override suspend fun watch(sendId: Long) = Unit

        override suspend fun watchSending() = Unit

        override fun retrying(sendId: Long) = Unit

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

    /** What the builder of an alert asks for, kept in memory: it reads no file. Filled before an alert is posted. */
    private val sure: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var counted = 0

    private class Failure(
        val note: FailedNote,
        val chatKey: String,
    )

    private class Sorted {
        val kept = ArrayList<FailedNote>()
        val failed = ArrayList<Failure>()

        /** The sends that stand failed, in the attempt that is noted. */
        val failedNow = HashSet<Long>()
        var isCountedGone = false
    }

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

    override fun retrying(sendId: Long) {
        sure -= sendId
    }

    /** For an alert that another part posts of a send that surely did not go: it may say "Not sent". */
    fun nowSure(key: AlertKey.Problem) {
        sure += key.id
    }

    override suspend fun look() {
        order.withLock {
            val before = notes.read() ?: return
            val sorted = sort(before)
            val all = sorted.kept + tell(sorted.failed, sorted.kept)
            if (sorted.isCountedGone && all.none { it.state == State.COUNTED }) alerts.removeCounting()
            sure += all.filter { it.state.isTold && it.id in sorted.failedNow }.map { it.id }
            counted = all.count { it.state == State.COUNTED }
            if (all != before || notes.isBehind) notes.write(all)
        }
    }

    // What has become of each send that is noted. Takes away the alerts of those that are done with.
    private suspend fun sort(before: List<FailedNote>): Sorted {
        val sorted = Sorted()
        before.forEach { note ->
            val found = records.read { Found(it.send(note.id)) }
            val send = found?.send
            when {
                found == null -> {
                    sorted.kept += note
                }

                // Gone, back in the draft, or sent after all.
                send == null || send.state !in WAITED_FOR -> {
                    sure -= note.id
                    alerts.takeAway(note)
                    sorted.isCountedGone = sorted.isCountedGone || note.state == State.COUNTED
                }

                note.state == State.WATCHED && send.state == SendState.FAILED -> {
                    sorted.failedNow += note.id
                    sorted.failed += Failure(note.copy(attempt = send.attempt), send.chatKey)
                }

                else -> {
                    // Another try that has not failed: nothing said of the last holds for it.
                    val isThisTry = send.state == SendState.FAILED && send.attempt == note.attempt
                    if (isThisTry) sorted.failedNow += note.id else sure -= note.id
                    sorted.kept += note
                }
            }
        }
        return sorted
    }

    /** How many sends the counting alert stands for. */
    fun count(): Int = counted

    /** Whether the alert [key] may say "Not sent": it was posted for a send that failed. */
    fun isSendSure(key: AlertKey.Problem): Boolean = key.kind == ProblemKind.UNSENT && key.id in sure

    // Another attempt takes away what was said of the last.
    private fun watch(send: SendRow) {
        val all = notes.read() ?: return
        val old = all.firstOrNull { it.id == send.id }
        if (old?.attempt == send.attempt) return
        val others = all - listOfNotNull(old).toSet()
        if (old != null) {
            alerts.takeAway(old)
            if (old.state == State.COUNTED && others.none { it.state == State.COUNTED }) {
                counted = 0
                alerts.removeCounting()
            }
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
                loud.map { failure ->
                    sure += failure.note.id
                    quietly(Unit) { alerts.problem(alone(failure.note.id), failure.chatKey) }
                    failure.note.copy(state = State.ALONE, atMs = now)
                }
            } else {
                recent.filter { it.state == State.ALONE }.forEach { note ->
                    alerts.takeAway(note)
                    kept[kept.indexOf(note)] = note.copy(state = State.COUNTED)
                }
                val added = loud.map { it.note.copy(state = State.COUNTED, atMs = now) }
                sure += added.map { it.id }
                counted = added.size + kept.count { it.state == State.COUNTED }
                quietly(Unit) { alerts.problem(AlertKey.Problem(ProblemKind.UNSENT_MANY), null) }
                added
            }
    }
}

private fun alone(id: Long) = AlertKey.Problem(ProblemKind.UNSENT, id)

private fun MessageAlerts.takeAway(note: FailedNote) {
    if (note.state == State.ALONE) quietly(Unit) { remove(alone(note.id)) }
}

private fun MessageAlerts.removeCounting() {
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
