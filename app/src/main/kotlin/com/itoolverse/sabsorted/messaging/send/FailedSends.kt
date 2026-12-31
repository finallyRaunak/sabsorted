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

/** Nothing is left to say of a send in one of these. */
private val DONE_WITH = listOf(SendState.DRAFT, SendState.SENT, SendState.DELIVERED)

/** The attempt of a note made while the database gave no answer. */
private const val NOT_KNOWN = -1

/** Up to this many failures are told one by one; more are counted in one alert. */
private const val MOST_APART = 3

/** Failures told within this of each other are counted together. */
private const val TOGETHER_MS = 600_000L

/**
 * Posts "not sent" for a send that Android had and that failed afterwards, once for each send and attempt, also
 * over an end of the process: a small file in the app's private storage, of ids and times only, notes what is
 * watched and what was told. A failure is noted as told after its alert was handed over, so that an end in
 * between posts the same alert again. Nothing is told of a send that may have gone, or whose chat is on screen.
 * The alerts of one send, those that other parts have posted by [post] included, go when it is tried again,
 * given back, found sent or deleted: [look] is to be called after those.
 */
@Suppress("LongParameterList", "TooManyFunctions") // Each is one thing from outside, or one act.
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

    /**
     * Posts an alert that another part has to tell, of the send [key] names where [isOfSend]. [isSure]: it surely
     * did not go, so the alert may say "Not sent". The send is noted before the alert is posted, so that an end
     * of the process leaves no alert that nothing takes away; and as told only after it, so that a failure is
     * still told. Nothing is posted for a send that is sent, or gone.
     */
    suspend fun post(
        key: AlertKey.Problem,
        chatKey: String?,
        isSure: Boolean,
        isOfSend: Boolean = true,
    ) {
        order.withLock {
            val found = if (isOfSend) records.read { Found(it.send(key.id)) } else null
            val send = found?.send
            if (found != null && (send == null || send.state in DONE_WITH)) return
            val note = if (isOfSend) noteFor(key.id, send?.attempt) else null
            // The counting alert stands for it already.
            if (note?.state == State.COUNTED && key.kind == ProblemKind.UNSENT) return
            if (isSure) sure += key.id else sure -= key.id
            alerts.problem(key, chatKey)
            // "Choose a SIM" tells of the failure, as "Not sent" does.
            val isTold = isSure || key.kind == ProblemKind.CHOOSE_SIM
            if (note != null && isTold && !note.state.isTold) keep(note.copy(state = State.ALONE, atMs = clock()))
        }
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
        before.forEach { noted ->
            val found = records.read { Found(it.send(noted.id)) }
            val send = found?.send
            if (found == null) {
                sorted.kept += noted
            } else if (send == null || send.state in DONE_WITH) {
                drop(noted, sorted)
            } else {
                place(current(noted, send, sorted), send, sorted)
            }
        }
        return sorted
    }

    // Gone, back in the draft, or sent after all.
    private fun drop(
        note: FailedNote,
        sorted: Sorted,
    ) {
        sure -= note.id
        alerts.takeAway(note.id)
        sorted.isCountedGone = sorted.isCountedGone || note.state == State.COUNTED
    }

    // [noted] as it stands for the try that [send] is at: nothing said of an earlier one holds for it.
    private fun current(
        noted: FailedNote,
        send: SendRow,
        sorted: Sorted,
    ): FailedNote {
        if (noted.attempt == send.attempt) return noted
        if (noted.attempt != NOT_KNOWN) drop(noted, sorted)
        val state = if (noted.attempt == NOT_KNOWN) noted.state else State.WATCHED
        return FailedNote(noted.id, send.attempt, state, clock())
    }

    private fun place(
        note: FailedNote,
        send: SendRow,
        sorted: Sorted,
    ) {
        val isFailed = send.state == SendState.FAILED
        if (isFailed) sorted.failedNow += note.id else sure -= note.id
        if (isFailed && note.state == State.WATCHED) {
            sorted.failed += Failure(note, send.chatKey)
        } else {
            sorted.kept += note
        }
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
        if (old != null) takeAway(old, others)
        notes.write(others + FailedNote(send.id, send.attempt, State.WATCHED, clock()))
    }

    private fun takeAway(
        old: FailedNote,
        others: List<FailedNote>,
    ) {
        alerts.takeAway(old.id)
        if (old.state == State.COUNTED && others.none { it.state == State.COUNTED }) {
            counted = 0
            alerts.removeCounting()
        }
    }

    // The note of this send, written before anything is posted of it. [attempt] is null where it cannot be read.
    private fun noteFor(
        id: Long,
        attempt: Int?,
    ): FailedNote? {
        val all = notes.read() ?: return null
        val old = all.firstOrNull { it.id == id }
        val isOfThisTry = old != null && (attempt == null || old.attempt == attempt)
        if (old != null && !isOfThisTry) takeAway(old, all - old)
        return old?.takeIf { isOfThisTry }
            ?: FailedNote(id, attempt ?: NOT_KNOWN, State.WATCHED, clock()).also(::keep)
    }

    private fun keep(note: FailedNote) {
        val all = notes.read() ?: return
        notes.write(all.filterNot { it.id == note.id } + note)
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
                    alerts.removeAlone(note.id)
                    kept[kept.indexOf(note)] = note.copy(state = State.COUNTED)
                }
                // Another part may have said "Not sure" of one of these.
                loud.forEach { alerts.removeAlone(it.note.id) }
                val added = loud.map { it.note.copy(state = State.COUNTED, atMs = now) }
                sure += added.map { it.id }
                counted = added.size + kept.count { it.state == State.COUNTED }
                quietly(Unit) { alerts.problem(AlertKey.Problem(ProblemKind.UNSENT_MANY), null) }
                added
            }
    }
}
