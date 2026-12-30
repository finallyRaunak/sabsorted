// The order of the work at a start of the process, and what follows a received message.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

enum class StartReason {
    /** The app was opened, the phone started or the app was updated. */
    PROCESS,
    ROLE_REGAINED,
    TIME_SET,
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
    SNAPSHOT("snapshot", needsDatabase = true),
    AFTER_SORTING("after-sorting", needsDatabase = true),
    STORAGE("storage"),
}

/**
 * [work] does one step. [sort] is the data layer's work for one message. A step that fails stops no other; an
 * Error is not caught, and reaches the app's handler.
 */
class MessagingStart(
    private val reduced: ReducedState,
    private val sort: suspend (MessageRef) -> Unit,
    private val work: suspend (StartStepName) -> Unit,
) {
    private val begun = AtomicBoolean()
    private val turn = Mutex()

    /** The whole start, once in a process. Later, what the reason asks for. */
    suspend fun run(reason: StartReason) {
        turn.withLock {
            val isFirst = begun.compareAndSet(false, true)
            when {
                // What was paused or left unsettled without the role goes on again.
                isFirst || reason == StartReason.ROLE_REGAINED -> all()

                reason == StartReason.TIME_SET -> steps(CHECKS)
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
        ref?.let { sorted(it) }
        // A held one is tried at once. The last time seen is noted once a message is in the store.
        steps(listOfNotNull(StartStepName.HELD.takeIf { ref == null }, StartStepName.CLOCK, StartStepName.STORAGE))
    }

    // The message the process started for is sorted once no alert is owed, as sorting may wait for a database.
    private suspend fun all(ref: MessageRef? = null) {
        val (first, rest) = StartStepName.entries.partition { it <= StartStepName.MISSED }
        steps(first)
        ref?.let { sorted(it) }
        steps(rest)
    }

    private suspend fun steps(names: List<StartStepName>) =
        names.forEach { name ->
            val isLeftOut = (reduced.isOn && name.needsDatabase) || reduced.leavesOut(name.word)
            if (!isLeftOut) quietly(name.word) { work(name) }
        }

    private suspend fun sorted(ref: MessageRef) {
        if (!reduced.isOn) quietly(SORT) { sort(ref) }
    }

    // What was thrown may quote a message, and is dropped. The next start tries the step again.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun quietly(
        step: String,
        work: suspend () -> Unit,
    ) {
        try {
            Step.running(step) { work() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            return
        }
    }

    private companion object {
        const val SORT = "sort"
        val CHECKS = listOf(StartStepName.CLOCK, StartStepName.FLOOR, StartStepName.MISSED)
    }
}
