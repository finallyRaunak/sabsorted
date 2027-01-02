// The order of the work at a start of the process, and what follows a received message.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

enum class StartReason {
    /** The app was opened, the phone started or the app was updated. */
    PROCESS,
    ROLE_REGAINED,
    TIME_SET,

    /** A screen of the app was opened. */
    APP_OPENED,
}

/** The steps of a start, in the order they are taken. [word] is what an end by an error is noted under. */
enum class StartStepName(
    val word: String,
    val needsDatabase: Boolean = false,
) {
    HELD("held"),
    RESERVE("reserve"),
    CLOCK("clock"),
    FLOOR("floor"),
    MISSED("missed"),
    SENDS("sends"),
    DOWNLOADS("downloads"),
    DATA("data-start", needsDatabase = true),
    REMOVALS("removals", needsDatabase = true),
    RESTORE("restore", needsDatabase = true),
    BACKUPS("backups", needsDatabase = true),
    SNAPSHOT("snapshot", needsDatabase = true),
    APP_OPENED("app-opened", needsDatabase = true),
    AFTER_SORTING("after-sorting", needsDatabase = true),
    STORAGE("storage"),
}

/**
 * [work] does one step. [sort] is the data layer's work for one message, [fetch] the download of the picture of
 * one whose notice has arrived; it needs no more of the databases than user.db. A step that fails stops no
 * other; an Error is not caught, and reaches the app's handler.
 */
class MessagingStart(
    private val reduced: ReducedState,
    private val sort: suspend (MessageRef) -> Unit,
    private val fetch: suspend (MessageRef) -> Unit,
    private val isMissedWhole: () -> Boolean = { true },
    /** The application's, for the one repeat that comes by itself. */
    private val scope: CoroutineScope? = null,
    private val work: suspend (StartStepName) -> Unit,
) {
    private val begun = AtomicBoolean()
    private val openingWaits = AtomicBoolean()
    private val turn = Mutex()

    /** The last check for missed alerts could not finish. */
    private val isOwed = AtomicBoolean()
    private val repeatAsked = AtomicBoolean()

    /**
     * The whole start, once in a process; later, what the reason asks for. [onAlerted] is called once the
     * missed alerts are out, or at the end where they are not looked for.
     */
    suspend fun run(
        reason: StartReason,
        onAlerted: () -> Unit = {},
    ) {
        val told = AtomicBoolean()
        val tell = { if (told.compareAndSet(false, true)) onAlerted() }
        val isOpening = reason == StartReason.APP_OPENED
        // Openings while a start runs follow it once.
        if (isOpening && !openingWaits.compareAndSet(false, true)) return tell()
        var isWaiting = isOpening
        try {
            turn.withLock {
                if (isWaiting) openingWaits.set(false)
                isWaiting = false
                stepsFor(reason, tell)
            }
        } finally {
            // Cancelled before its turn: the next opening is not to wait for this one.
            if (isWaiting) openingWaits.set(false)
        }
        tell()
    }

    private suspend fun stepsFor(
        reason: StartReason,
        tell: () -> Unit,
    ) {
        val isFirst = begun.compareAndSet(false, true)
        when {
            // Also for an opening: the data layer's start does what an opening does. And what was paused or left
            // unsettled without the role goes on again.
            isFirst || reason == StartReason.ROLE_REGAINED -> {
                all(onAlerted = tell)
            }

            reason == StartReason.TIME_SET -> {
                steps(CHECKS, tell)
            }

            reason == StartReason.APP_OPENED -> {
                steps(OPENING, tell)
            }
        }
    }

    /**
     * After a received message is safe and its alert posted; [ref] is null for a held one. It waits for no start
     * that another call is making.
     */
    suspend fun received(ref: MessageRef?) {
        if (begun.compareAndSet(false, true)) {
            turn.withLock { all(ref) }
            return
        }
        // Before the sorting, so that no alert waits for a database.
        if (isOwed.get()) steps(OWED)
        ref?.let {
            sorted(it)
            fetched(it)
        }
        // A held one is tried at once; the row of a notice that the try saves comes back here, and is fetched.
        // The last time seen is noted once a message is in the store.
        steps(listOfNotNull(StartStepName.HELD.takeIf { ref == null }, StartStepName.CLOCK, StartStepName.STORAGE))
    }

    // The message the process started for is sorted once no alert is owed, as sorting may wait for a database.
    private suspend fun all(
        ref: MessageRef? = null,
        onAlerted: () -> Unit = {},
    ) {
        val (first, rest) =
            (StartStepName.entries - StartStepName.APP_OPENED).partition { it <= StartStepName.MISSED }
        steps(first, onAlerted)
        ref?.let { sorted(it) }
        steps(rest)
        // The download step has fetched it, unless that step is left out.
        ref?.let { if (reduced.leavesOut(StartStepName.DOWNLOADS.word)) fetched(it) }
    }

    private suspend fun steps(
        names: List<StartStepName>,
        onAlerted: () -> Unit = {},
    ) = names.forEach { name ->
        val isLeftOut = (reduced.isOn && name.needsDatabase) || reduced.leavesOut(name.word)
        val isDone = !isLeftOut && quietly(name.word) { work(name) }
        if (name == StartStepName.MISSED) {
            if (!isLeftOut) checked(isDone && isMissedWhole())
            onAlerted()
        }
    }

    // A check that could not finish is made again at the next message, opening or return of the role, and once
    // by itself while the process lives.
    private fun checked(isWhole: Boolean) {
        isOwed.set(!isWhole)
        if (isWhole) {
            repeatAsked.set(false)
        } else if (scope != null && repeatAsked.compareAndSet(false, true)) {
            scope.launch {
                delay(REPEAT_MS)
                turn.withLock { if (isOwed.get()) steps(OWED) }
            }
        }
    }

    private suspend fun sorted(ref: MessageRef) {
        if (!reduced.isOn) quietly(SORT) { sort(ref) }
    }

    private suspend fun fetched(ref: MessageRef) {
        if (ref.kind == MessageKind.MMS && !reduced.leavesOut(FETCH)) quietly(FETCH) { fetch(ref) }
    }

    // What was thrown may quote a message, and is dropped. The next start tries the step again.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun quietly(
        step: String,
        work: suspend () -> Unit,
    ): Boolean =
        try {
            Step.running(step) { work() }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            false
        }

    private companion object {
        const val SORT = "sort"
        const val FETCH = "fetch"
        const val REPEAT_MS = 30_000L
        val OWED = listOf(StartStepName.FLOOR, StartStepName.MISSED)
        val CHECKS = listOf(StartStepName.CLOCK) + OWED
        val OPENING =
            listOf(StartStepName.HELD, StartStepName.RESERVE) + CHECKS +
                listOf(StartStepName.APP_OPENED, StartStepName.AFTER_SORTING)
    }
}
