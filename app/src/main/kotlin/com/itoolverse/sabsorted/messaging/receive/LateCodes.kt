// A code that only full sorting recognised sounds once (DATA-16, ALERT-4).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.textOf
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.parser.AlertChannel
import com.itoolverse.sabsorted.parser.IncomingMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId

/**
 * [again] looks at a message once more, when its hand is released. [read] gives those of the refs that
 * Android's store has, and nothing when it gives no answer.
 */
@Suppress("LongParameterList") // What it reads, asks and alerts with.
class LateCodes(
    private val parts: ReceiveParts,
    private val inHand: InHand,
    private val phone: CheckedPhone,
    private val rows: CodeRows,
    private val read: suspend (List<MessageRef>) -> List<StoredMessage>,
    private val alerted: AlertMemory,
    holdMemory: HoldMemory = HoldMemory.process,
    private val turn: Mutex = Mutex(),
    private val checks: BoundedCheck = BoundedCheck(),
    private val unsavedWaitMs: Long = 2_000,
    /** Looks at these once more. It returns at once. */
    private val again: (List<MessageRef>) -> Unit = {},
    ownNumbers: suspend () -> OwnNumbers = { OwnNumbers() },
) : AfterSorting {
    private val history = LateHistory(parts, alerted, holdMemory, checks, ownNumbers)

    override suspend fun run(refs: Collection<MessageRef>?) {
        if (!phone.access.isReady()) return
        turn.withLock {
            if (inHand.hasUnsaved) inHand.awaitEmpty(unsavedWaitMs)
            due(refs).forEach { alertOnce(it) }
        }
    }

    // Oldest first, the copies of one delivery together.
    private suspend fun due(refs: Collection<MessageRef>?): List<List<Late>> {
        val window = phone.window(parts.alertFloor().now())
        val asked = refs?.toSet()
        val (sounded, others) =
            rows
                .unalerted(
                    window.sinceMs,
                    window.aboveId(MessageKind.SMS) ?: Long.MAX_VALUE,
                    window.aboveId(MessageKind.MMS) ?: Long.MAX_VALUE,
                ).partition { alerted.of(AlertKey.Row(it.ref, it.dateMs)) == Heard.ON_CODES }
        // Sounded before its row was there: written now, whether or not the message can be read.
        sounded.forEach { rows.setAlerted(it.ref, it.dateMs) }
        val candidates = others.filter { (asked == null || it.ref in asked) && !isStillInHand(it.ref) }
        if (candidates.isEmpty()) return emptyList()
        val dates = candidates.associate { it.ref to it.dateMs }
        return read(candidates.map { it.ref })
            // A row of another date is of a message that had this id before.
            .filter { dates[it.ref] == it.dateMs && isDue(it, window) }
            .sortedWith(compareBy({ listDateOf(it.dateMs, it.dateSentMs) }, { it.ref.id }))
            .groupBy(::deliveryOf)
            .values
            .map { copies -> copies.map { history.of(it) } }
    }

    private fun isStillInHand(ref: MessageRef) = inHand.afterRelease(ref) { again(listOf(ref)) }

    private fun isDue(
        message: StoredMessage,
        window: AlertWindow,
    ): Boolean {
        val ref = message.ref
        return message.box == MessageBox.INBOX &&
            !message.isRead &&
            window.counts(ref.kind, ref.id, message.dateMs, message.dateSentMs) &&
            !window.isOthers(ref.kind, parts.receiveStore().creatorOf(ref))
    }

    // One alert for all the copies of a delivery, and none where one of them has sounded.
    private suspend fun alertOnce(copies: List<Late>) {
        val heard = copies.mapNotNull { it.heard }
        val first = copies.firstOrNull { it.heard != Heard.HELD_BACK } ?: return
        when {
            // It has sounded: written, so that no later process sounds it again.
            Heard.ON_CODES in heard || Heard.SOUNDED in heard -> rows.note(copies)

            alert(first, copies.size == 1) -> rows.note(copies)
        }
    }

    /** True once there is nothing more to do about this delivery: it shows as a code, or was swiped as one. */
    private suspend fun alert(
        late: Late,
        isAlone: Boolean,
    ): Boolean {
        if (isBlocked(late.saved)) return false
        return hasShown(late, isAlone) || sound(late)
    }

    // Where this process has heard nothing, an earlier one may have, or have held it back as a repeat.
    private fun hasShown(
        late: Late,
        isAlone: Boolean,
    ) = (late.heard == null && receiving { parts.isAlertedInStore(late, isAlone, checks) } == true) ||
        receiving { parts.messageAlerts().isShowingAsCode(late.key) } == true

    private suspend fun sound(late: Late): Boolean {
        val hand = inHand.take()
        hand.savedAs(late.ref)
        val ended = CompletableDeferred<AlertEnd>()
        val alert = alertOf(late)
        val isTaken =
            receiving {
                parts.messageAlerts().post(alert) { end ->
                    ended.complete(end)
                    hand.release()
                }
            } != null
        if (!isTaken) hand.release()
        // Posted to sound and on no one's held list, it is held back only where this code was swiped away.
        val end = if (isTaken) withTimeoutOrNull(CONFIRM_MS) { ended.await() } else null
        return end == AlertEnd.SHOWING || end == AlertEnd.HELD_BACK
    }

    private fun isBlocked(message: SavedMessage): Boolean {
        val state = parts.alertStateFile().read() ?: return false
        return state.senderKeyOf(message.sender, message.subId, parts.numberFormatter()) in state.blocked
    }

    private fun alertOf(late: Late): NewAlert {
        val message = late.message
        val codes =
            checks.run {
                val incoming =
                    IncomingMessage(
                        message.sender,
                        textOf(message),
                        Instant.ofEpochMilli(message.dateMs),
                        ZoneId.systemDefault(),
                    )
                parts.messageSorter().sort(incoming).codes
            }
        val chatKey = judge(late.saved, parts, checks).chatKey
        val judged = Judged(AlertWay.SOUND, AlertChannel.CODES, codes, chatKey)
        return alertsOf(late.saved, judged, null, "").single()
    }

    private companion object {
        const val CONFIRM_MS = 10_000L
    }
}

private suspend fun CodeRows.note(copies: List<Late>) = copies.forEach { setAlerted(it.ref, it.message.dateMs) }

// The store marks a message once it is alerted. One the quick check finds to be a code was alerted as one, on the
// codes channel, unless it may have made no sound then. Any other is a repeat by the test of the receive steps,
// asked of the later row alone: it holds of both rows of a pair, and the first is the one that rings.
private fun ReceiveParts.isAlertedInStore(
    late: Late,
    isAlone: Boolean,
    checks: BoundedCheck,
): Boolean {
    val saved = late.saved
    val wasHeard = wasHeardAsCode(saved, checks)
    val sent = saved.sentAtMs?.takeIf { it > 0 }
    // Whatever the SIM, as the receive steps have it.
    val sms = NewSms(saved.sender, saved.body.orEmpty(), saved.arrivedAtMs, sent, null)
    val rows = (receiveStore().findSms(sms, 0) as? StoreAnswer.Rows)?.value.orEmpty()
    // Only an SMS is in that table, and an id of a picture message is another's there.
    val isOwn = late.ref.kind == MessageKind.SMS && rows.any { it.id == late.ref.id && it.isSeen }
    val isCopy = isAlone && sent != null && rows.any { it.id < late.ref.id && it.isSeen }
    return (isOwn && wasHeard) || isCopy
}
