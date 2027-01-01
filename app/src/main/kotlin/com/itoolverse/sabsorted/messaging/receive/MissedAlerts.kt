// Alerts what was saved or held and never alerted (DATA-18, DATA-19 step 3).
package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.UnseenRow
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.hand.InHand
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private class Unseen(
    val rows: List<UnseenRow>,
    val isWhole: Boolean,
)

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
 * all checks that alert, so that no two alert the same message. [sorted] tells what the rows of those already
 * sorted say.
 */
@Suppress("LongParameterList") // What it reads, asks and alerts with.
class MissedAlerts(
    private val parts: ReceiveParts,
    private val inHand: InHand,
    private val phone: CheckedPhone,
    private val notices: () -> HeldNotices,
    sorted: suspend (Map<MessageRef, Long>) -> Map<MessageRef, SortedAs>,
    private val turn: Mutex = Mutex(),
    checks: BoundedCheck = BoundedCheck(),
    private val memory: HoldMemory = HoldMemory.process,
    private val unsavedWaitMs: Long = 2_000,
    /** Gives those of the refs that Android's store has, for the people of a picture message. */
    private val read: suspend (List<MessageRef>) -> List<StoredMessage> = { emptyList() },
    private val ownNumbers: suspend () -> OwnNumbers = { OwnNumbers() },
    readWaitMs: Long = 2_000,
) {
    private val heldDue = HeldDue(parts, notices, memory)
    private val posting = MissedPosting(parts, inHand, sorted, checks, readWaitMs)

    /** False when the check could not finish, and something may still be owed. */
    suspend fun run(): Boolean {
        if (!phone.access.isReady()) return true
        return turn.withLock {
            // A delivery between its arrival and its row is given a moment: its row is then known to be in hand.
            if (inHand.hasUnsaved) inHand.awaitEmpty(unsavedWaitMs)
            val mayBeInDelivery = inHand.hasUnsaved
            val window = phone.window(parts.alertFloor().now())
            val unseen = settled()
            val (ours, silent) =
                unseen.rows.filterNot { window.isUnclear(it.creator) }.partition {
                    !window.isOthers(it.ref.kind, it.creator) &&
                        window.counts(it.ref.kind, it.ref.id, it.dateMs, it.sentMs)
                }
            if (!mayBeInDelivery) silent.forEach(::markSeen)
            val held = if (mayBeInDelivery) emptyList() else heldDue.messages()
            val isAlerted = posting.alert(ours.map(::unreadOf) + held, ::withChats)
            cancelMoved()
            isAlerted && unseen.isWhole && !mayBeInDelivery && !window.isUndecided
        }
    }

    // A downloaded picture message is keyed by everyone in it, which its row here does not tell.
    private suspend fun withChats(messages: List<SavedMessage>): List<SavedMessage> {
        val refs = messages.mapNotNull { (it.kept as? Kept.Row)?.ref }
        val byRef = orNull { read(refs) }.orEmpty().associateBy { it.ref }
        return messages.map { message ->
            val ref = (message.kept as? Kept.Row)?.ref
            val whole = byRef[ref]?.takeIf { it.dateMs == message.arrivedAtMs }
            message.with(wholeChat(whole, parts, ownNumbers))
        }
    }

    // Read twice: one that was settled between the first read and the look at the hand is seen in the second.
    private fun settled(): Unseen {
        val first = unseen()
        val free = first.rows.filterNot { inHand.holds(it.ref) }
        if (free.isEmpty()) return Unseen(free, first.isWhole)
        val second = unseen()
        val still = second.rows.map { it.ref }.toSet()
        return Unseen(free.filter { it.ref in still }, first.isWhole && second.isWhole)
    }

    // What one kind gives is looked at also when the other gives no answer.
    private fun unseen(): Unseen {
        val answers = MessageKind.entries.map { parts.receiveStore().unseen(it, 0) as? StoreAnswer.Rows }
        return Unseen(answers.flatMap { it?.value.orEmpty() }, answers.none { it == null })
    }

    private fun markSeen(row: UnseenRow) {
        if (!inHand.holds(row.ref)) parts.receiveStore().setSeen(row.ref, row.dateMs, true)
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

// The chat of a downloaded picture message is not known until it is read.
private fun unreadOf(row: UnseenRow): SavedMessage {
    val content =
        when {
            row.isNotice -> AlertContent.PICTURE_WAITING

            // A downloaded picture message alerts as a message, its words not being at hand here.
            row.ref.kind == MessageKind.MMS -> AlertContent.TEXT

            row.body == null -> AlertContent.UNREADABLE

            else -> AlertContent.TEXT
        }
    val chat = Chat(null).takeIf { row.ref.kind == MessageKind.MMS && !row.isNotice }
    return SavedMessage(Kept.Row(row.ref), row.sender, row.body, row.subId, row.dateMs, row.sentMs, content, chat)
}
