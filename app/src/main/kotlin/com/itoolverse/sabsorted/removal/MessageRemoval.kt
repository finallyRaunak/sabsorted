// The runs of removal: what is asked for by hand, what is due, and what an earlier run left.

package com.itoolverse.sabsorted.removal

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.DeleteItemRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.messaging.receive.afterCorrection
import com.itoolverse.sabsorted.messaging.receive.isOver
import com.itoolverse.sabsorted.messaging.receive.isToCorrect
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

private const val BATCH = 100

/** [Removal]. Every run that removes holds the removal lock. Nothing is thrown but a cancellation. */
@Suppress("TooManyFunctions") // One for each way in, and what they share.
class MessageRemoval(
    private val parts: RemovalParts,
) : Removal {
    private val conditions = Conditions(parts)
    private val items = Items(parts, conditions)
    private val codes = OldCodes(parts, conditions)
    private val process = UUID.randomUUID().toString()

    /** For the start of a process, a return of the role and an opening of the app. Nothing is to wait for it. */
    suspend fun atStart() {
        quietly(Unit) { confirmFirst() }
        weekly()
    }

    /** For the weekly job: what was left, old codes, and what is due. */
    suspend fun weekly() {
        recover()
        binOldCodes()
        emptyDue()
    }

    override suspend fun deleteForever(messages: List<MessageHandle>): RemovalEnd {
        if (!parts.access.isReady()) return RemovalEnd(stopped = RemovalWait.NO_ROLE)
        return quietly(RemovalEnd(stopped = RemovalWait.UNAVAILABLE)) {
            parts.locks.removal.withLock {
                val (work, asked) = createByHand(messages)
                val end =
                    work?.let { stopping(listOf(it), false) { stopped -> run(it, false, stopped) } } ?: RemovalEnd()
                parts.tidyIndex()
                end.copy(kept = end.kept + messages.size - asked)
            }
        }
    }

    override suspend fun recover() =
        quietly(Unit) {
            // Before anything automatic: a process started by a job has not looked at the clock.
            val isClockNoted = parts.clock.note()
            parts.locks.removal.withLock {
                val unfinished = parts.databases.requireUser { it.removals().unfinished() }
                if (unfinished.isNotEmpty()) {
                    // First, and before the wait for a backup: a new message may be given the id of one that is gone.
                    unfinished.forEach { work -> eachBatch(work.id) { clean(it) } }
                    stopping(unfinished, isClockNoted) { stopped ->
                        unfinished.forEach { run(it, isClockNoted, stopped) }
                    }
                    parts.tidyIndex()
                }
            }
        }

    override suspend fun emptyDue() =
        quietly(Unit) {
            // The clock is looked at first: where that cannot be saved, nothing is removed.
            if (parts.access.isReady() && parts.clock.note()) {
                parts.locks.removal.withLock {
                    if (correctBinTimes() && conditions.wait() == null) removeDue()
                }
            }
        }

    override suspend fun binOldCodes() =
        quietly(Unit) {
            if (parts.clock.note()) parts.locks.removal.withLock { codes.bin() }
        }

    override suspend fun confirmLimit(limit: BinLimit): Boolean =
        quietly(false) {
            // First, so that a jump not yet noted is covered by this confirmation and does not undo it.
            val isClockNoted = parts.clock.note()
            // What a restore still brings has not been seen yet: its own hold stays until it is over.
            val isRestoring = parts.isRestoring()
            val isSaved =
                isClockNoted &&
                    parts.settings.update { it.copy(binLimit = limit) } &&
                    parts.phoneState.update {
                        it.copy(
                            confirmedBinLimit = limit,
                            purgeSuspended = false,
                            restoreSuspendsPurge = it.restoreSuspendsPurge && isRestoring,
                        )
                    }
            // One may have begun since it was asked, and its hold must not be the one just lifted.
            if (isSaved && conditions.isRestoring()) {
                parts.phoneState.update { it.copy(restoreSuspendsPurge = true) }
            }
            isSaved
        }

    override suspend fun waitsBecause(): RemovalWait? =
        quietly(RemovalWait.UNAVAILABLE) {
            if (conditions.settings()?.binLimit == BinLimit.NEVER) null else conditions.wait()
        }

    // The first start ever confirms the default. Anything that says something was lost, or a limit other than the
    // default, waits for the person (DATA-40).
    private suspend fun confirmFirst() {
        val limit = AppSettings().binLimit
        // The settings first: reading damaged ones notes that they were reset.
        if (conditions.settings()?.binLimit != limit) return
        parts.phoneState.update { phone ->
            val isFirst =
                phone.confirmedBinLimit == null && !phone.isPurgeSuspended && !phone.settingsWereReset &&
                    !phone.phoneStateWasReset && phone.userDataSetAsideAt == null
            if (isFirst) phone.copy(confirmedBinLimit = limit) else phone
        }
    }

    private suspend fun removeDue() {
        clearHold()
        val latest = conditions.latestDueBin() ?: return
        if (!parts.databases.requireUser { it.removals().hasDue(latest) }) return
        val work = newWork()
        parts.databases.requireUser { user ->
            user.withWriteTransaction {
                user.removals().insertWork(work)
                user.removals().addDue(work.id, latest)
            }
        }
        stopping(listOf(work), true) { stopped -> run(work, true, stopped) }
        parts.tidyIndex()
    }

    // A backup is stopped only where something may be deleted now: an item that waits for good would otherwise
    // stop one at every run. [work] is told whether it was, and deletes only then.
    private suspend fun <T> stopping(
        works: List<OperationRow>,
        mayBeAutomatic: Boolean,
        work: suspend (isBackupStopped: Boolean) -> T,
    ): T =
        if (works.any { mayDeleteAny(it.id, mayBeAutomatic) }) {
            parts.backups.stopFor { work(true) }
        } else {
            work(false)
        }

    private suspend fun mayDeleteAny(
        operationId: Long,
        mayBeAutomatic: Boolean,
    ): Boolean {
        var after = Long.MIN_VALUE
        do {
            val batch = parts.databases.requireUser { it.removals().open(operationId, after, BATCH) }
            // What cannot be told counts as yes.
            if (batch.any { quietly(true) { items.mayDelete(it, mayBeAutomatic) } }) return true
            after = batch.lastOrNull()?.decisionId ?: after
        } while (batch.size == BATCH)
        return false
    }

    // Each on its own: one that fails holds up no other.
    private suspend fun clean(batch: List<DeleteItemRow>) =
        batch.forEach { quietly(Unit) { items.cleanGone(listOf(it)) } }

    // A hold that is over goes; one that started since stays, as it is not over.
    private suspend fun clearHold() {
        val time = parts.time
        parts.phoneState.update { phone ->
            val isOver = phone.jump?.isOver(time.nowMs(), time.elapsedMs(), time.bootCount()) == true
            if (isOver) phone.copy(jump = null) else phone
        }
    }

    // What was binned while the clock was behind counts its days from now (DATA-37). True when nothing is left
    // to correct.
    private suspend fun correctBinTimes(): Boolean {
        val step = conditions.phone()?.binStep
        val time = parts.time
        val now = time.nowMs()
        if (step == null || !step.isToCorrect) return true
        // Under the decision lock, so that an Undo sees either the times before or that they were corrected.
        parts.decisionLock.withLock {
            parts.databases.requireUser { user ->
                val change =
                    user.withWriteTransaction {
                        val info = checkNotNull(user.dao().info()) { "user.db has no information row" }
                        val next = info.lastChange + 1
                        val isChanged = user.removals().correctBinTimes(step.toMs, now, next) > 0
                        if (isChanged) user.dao().putInfo(info.copy(lastChange = next))
                        if (isChanged) next else info.lastChange
                    }
                parts.decisionLock.corrected(step.toMs, now, change)
            }
        }
        return parts.catchUp.run() &&
            parts.phoneState.update {
                if (it.binStep == step) it.copy(binStep = step.afterCorrection(now)) else it
            }
    }

    private fun newWork(): OperationRow {
        val now = parts.time.nowMs()
        return OperationRow(Random.nextLong(), OperationType.DELETE_FOREVER, OperationState.RUNNING, process, now, now)
    }

    // The work and its items in one transaction, and how many of [messages] are in the bin as they were shown.
    private suspend fun createByHand(messages: List<MessageHandle>): Pair<OperationRow?, Int> {
        val work = newWork()
        val notes = binned(messages)
        if (notes.isEmpty()) return null to 0
        val items =
            notes.map { note ->
                DeleteItemRow(
                    work.id,
                    note.id,
                    note.kind,
                    checkNotNull(note.providerId),
                    note.exactPrint,
                    isAutomatic = false,
                    binAt = note.binAt,
                )
            }
        parts.databases.requireUser { user ->
            user.withWriteTransaction {
                user.removals().insertWork(work)
                user.removals().insertItems(items)
            }
        }
        return work to items.size
    }

    // The bin note of each message shown. Where its print is not the one shown, as for a part read since, the
    // store has to say that both are of the row.
    private suspend fun binned(messages: List<MessageHandle>): List<MessageDecisionRow> =
        messages.distinctBy { it.ref }.chunked(PAGE).flatMap { page ->
            val notes =
                parts.databases.requireUser { user ->
                    page.groupBy { it.ref.kind }.flatMap { (kind, ofKind) ->
                        user.dao().notesAt(kind, ofKind.map { it.ref.id })
                    }
                }
            val noteAt = notes.filter { it.binAt != null }.associateBy { it.kind to it.providerId }
            val found = page.mapNotNull { handle -> noteAt[handle.ref.kind to handle.ref.id]?.let { handle to it } }
            val (same, other) = found.partition { (handle, note) -> handle.exactPrint == note.exactPrint }
            same.map { it.second } + ofBoth(other)
        }

    @Suppress("ReturnCount") // Each early answer is plain.
    private suspend fun ofBoth(found: List<Pair<MessageHandle, MessageDecisionRow>>): List<MessageDecisionRow> {
        if (found.isEmpty()) return emptyList()
        val read = parts.store.read(found.map { it.first.ref }) as? StoreAnswer.Rows ?: return emptyList()
        val messages = read.value.associateBy { it.ref }
        val own = parts.ownNumbers()
        return found.mapNotNull { (handle, note) ->
            val message = messages[handle.ref]
            note.takeIf {
                message != null && isPrintOf(handle.exactPrint, message, own) &&
                    isExactPrintOf(note.exactPrint, message, own)
            }
        }
    }

    private suspend fun run(
        work: OperationRow,
        mayBeAutomatic: Boolean,
        isBackupStopped: Boolean,
    ): RemovalEnd {
        if (!claim(work)) return RemovalEnd()
        var end = RemovalEnd()
        eachBatch(work.id) { batch ->
            batch.forEach { item ->
                // One that fails waits, and the run goes on.
                if (end.stopped == null) {
                    val took = quietly(Took.Left) { items.take(item, mayBeAutomatic, isBackupStopped) }
                    end = counted(end, item, took)
                }
            }
        }
        val stopped = end.stopped
        when {
            stopped != null -> move(work.id, OperationState.PAUSED, stopped.name)
            end.waiting == 0 -> over(work.id)
        }
        return end
    }

    private suspend fun counted(
        end: RemovalEnd,
        item: DeleteItemRow,
        took: Took,
    ): RemovalEnd {
        // A removed one was marked in the step that found its row gone.
        if (took == Took.Dropped) {
            parts.databases.requireUser { it.removals().finish(item.operationId, item.decisionId) }
        }
        return when (took) {
            Took.Removed -> end.copy(removed = end.removed + 1)
            Took.Dropped -> end.copy(kept = end.kept + 1)
            Took.Left -> end.copy(waiting = end.waiting + 1)
            is Took.Paused -> end.copy(stopped = took.wait)
        }
    }

    // In batches, so that neither all items nor the database are held at once.
    private suspend fun eachBatch(
        operationId: Long,
        work: suspend (List<DeleteItemRow>) -> Unit,
    ) {
        var after = Long.MIN_VALUE
        do {
            val batch = parts.databases.requireUser { it.removals().open(operationId, after, BATCH) }
            if (batch.isNotEmpty()) work(batch)
            after = batch.lastOrNull()?.decisionId ?: after
        } while (batch.size == BATCH)
    }

    // From the state and owner it was read with (DATA-35): an earlier process may own it still.
    private suspend fun claim(work: OperationRow): Boolean =
        parts.databases.requireUser {
            val now = parts.time.nowMs()
            it.removals().change(work.id, work.state, work.owner, OperationState.RUNNING, process, now, null) == 1
        }

    private suspend fun move(
        id: Long,
        to: OperationState,
        error: String?,
    ) = parts.databases.requireUser {
        val now = parts.time.nowMs()
        it.removals().change(id, OperationState.RUNNING, process, to, process, now, error)
    }

    // Done and its items gone in one transaction: nothing looks at finished work again.
    private suspend fun over(id: Long) =
        parts.databases.requireUser { user ->
            user.withWriteTransaction {
                val now = parts.time.nowMs()
                val removals = user.removals()
                removals.change(id, OperationState.RUNNING, process, OperationState.DONE, process, now, null)
                removals.deleteItems(id)
                removals.deleteFinished()
            }
        }

    // What was thrown may quote a message, and is dropped. The next run goes on from what was saved.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun <T> quietly(
        otherwise: T,
        work: suspend () -> T,
    ): T =
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            otherwise
        }
}
