// Alerts what was saved or held and never alerted (DATA-18, DATA-19 step 3).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.UnseenRow
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.hand.InHand
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

private const val SUMMARY_ABOVE = 5

/** The phone as the checks for alerts see it. */
class CheckedPhone(
    val access: SmsAccess,
    val state: PhoneStateRepository,
    val ownPackage: String,
    val clock: () -> Long = System::currentTimeMillis,
    val elapsed: () -> Long,
    val bootCount: () -> Int,
) {
    internal suspend fun window(floorMs: Long?) =
        AlertWindow(state.readOrNull(), floorMs, ownPackage, clock(), elapsed(), bootCount())
}

/**
 * Run at every start, after any incoming message is stored, and when the role is regained. [turn] is one for
 * all checks that alert, so that no two alert the same message. [inSpam] gives those already sorted into Spam.
 */
@Suppress("LongParameterList") // What it reads, asks and alerts with.
class MissedAlerts(
    private val parts: ReceiveParts,
    private val inHand: InHand,
    private val phone: CheckedPhone,
    private val notices: () -> HeldNotices,
    private val inSpam: suspend (List<MessageRef>) -> Set<MessageRef>,
    private val turn: Mutex = Mutex(),
    private val checks: BoundedCheck = BoundedCheck(),
    private val memory: HoldMemory = HoldMemory.process,
    private val unsavedWaitMs: Long = 2_000,
) {
    private val heldDue = HeldDue(parts, notices, memory)

    /** A message to alert, in hand from before it is judged until its alert is settled. */
    private class Missed(
        val message: SavedMessage,
        val hand: Hand,
    ) {
        var judged = Judged()

        // A check that did not come back may have missed a code, and a code gets its own alert.
        val isCode get() = judged.codes?.isProtected ?: (message.body != null)
    }

    suspend fun run() {
        if (!phone.access.isReady()) return
        turn.withLock {
            // A delivery between its arrival and its row is given a moment: its row is then known to be in hand.
            if (inHand.hasUnsaved) inHand.awaitEmpty(unsavedWaitMs)
            val mayBeInDelivery = inHand.hasUnsaved
            val window = phone.window(parts.alertFloor().now())
            val (ours, silent) =
                settled().partition {
                    !window.isOthers(it.ref.kind, it.creator) &&
                        window.counts(it.ref.kind, it.ref.id, it.dateMs, it.sentMs)
                }
            if (!mayBeInDelivery) silent.forEach(::markSeen)
            val held = if (mayBeInDelivery) emptyList() else heldDue.messages()
            alert(ours.map(::savedOf) + held)
            cancelMoved()
        }
    }

    // Read twice: one that was settled between the first read and the look at the hand is seen in the second.
    private fun settled(): List<UnseenRow> {
        val free = unseen().filterNot { inHand.holds(it.ref) }
        if (free.isEmpty()) return free
        val still = unseen().map { it.ref }.toSet()
        return free.filter { it.ref in still }
    }

    private fun unseen(): List<UnseenRow> =
        MessageKind.entries.flatMap {
            (parts.receiveStore().unseen(it, 0) as? StoreAnswer.Rows)?.value.orEmpty()
        }

    private fun markSeen(row: UnseenRow) {
        if (!inHand.holds(row.ref)) parts.receiveStore().setSeen(row.ref, row.dateMs, true)
    }

    // Oldest first, so that the newest sounds last.
    private suspend fun alert(messages: List<SavedMessage>) {
        val missed =
            messages
                .sortedBy { listDateOf(it.arrivedAtMs, it.sentAtMs) }
                .map { message ->
                    val hand = inHand.take()
                    (message.kept as? Kept.Row)?.let { hand.savedAs(it.ref) }
                    Missed(message, hand)
                }
        val spam = sortedAsSpam(missed)
        missed.forEach { one ->
            val judged = judge(one.message, parts, checks)
            val isSpam = (one.message.kept as? Kept.Row)?.ref in spam
            one.judged = if (isSpam && judged.codes?.isProtected != true) judged.quietened() else judged
        }
        val loud = missed.filter { it.judged.way != AlertWay.HOLD_BACK }
        val counted = if (loud.size > SUMMARY_ABOVE) loud.filterNot { it.isCode } else emptyList()
        if (counted.isNotEmpty()) count(counted)
        (missed - counted.toSet()).forEach(::post)
    }

    private suspend fun sortedAsSpam(missed: List<Missed>): Set<MessageRef> {
        val refs = missed.mapNotNull { (it.message.kept as? Kept.Row)?.ref }
        return if (refs.isEmpty()) emptySet() else orNothing { inSpam(refs) }.orEmpty()
    }

    private fun alertOf(one: Missed) = alertsOf(one.message, one.judged, null, "").single()

    private fun post(one: Missed) {
        val isTaken = receiving { parts.messageAlerts().postMissed(alertOf(one)) { one.hand.release() } } != null
        if (!isTaken) one.hand.release()
    }

    private fun count(counted: List<Missed>) {
        val release = { counted.forEach { it.hand.release() } }
        val isTaken =
            receiving {
                val keys = counted.map { alertOf(it) }.map { it.key to it.listDateMs }
                parts.messageAlerts().count(keys) { release() }
            } != null
        if (!isTaken) release()
    }

    // A held message that has its row, or is gone, has no alert of its own any more (DATA-19).
    private fun cancelMoved() {
        if (inHand.hasUnsaved) return
        val alerts = parts.messageAlerts()
        // The alerts first: a file is there before its alert.
        val showing = alerts.heldShowing()
        if (showing.isEmpty()) return
        val files = parts.heldFiles()
        val ids = files.list().map { it.id }.toSet()
        if (files.isListWhole()) showing.filterNot { it.fileId in ids }.forEach(alerts::remove)
    }
}

// With no answer the alert sounds: better that than none.
@Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
private suspend fun <T> orNothing(work: suspend () -> T): T? =
    try {
        work()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Exception) {
        null
    }

private fun savedOf(row: UnseenRow): SavedMessage {
    val content =
        when {
            row.ref.kind == MessageKind.MMS -> AlertContent.PICTURE_WAITING
            row.body == null -> AlertContent.UNREADABLE
            else -> AlertContent.TEXT
        }
    return SavedMessage(Kept.Row(row.ref), row.sender, row.body, row.subId, row.dateMs, row.sentMs, content)
}
