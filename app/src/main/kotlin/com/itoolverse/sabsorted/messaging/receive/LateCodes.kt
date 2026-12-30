// A code that only full sorting recognised sounds once (DATA-16, ALERT-4).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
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

/** [read] gives those of the refs that Android's store has, and nothing when it gives no answer. */
@Suppress("LongParameterList") // What it reads, asks and alerts with.
class LateCodes(
    private val parts: ReceiveParts,
    private val inHand: InHand,
    private val phone: CheckedPhone,
    private val rows: CodeRows,
    private val read: suspend (List<MessageRef>) -> List<StoredMessage>,
    private val alerted: AlertMemory,
    private val turn: Mutex = Mutex(),
    private val checks: BoundedCheck = BoundedCheck(),
    private val unsavedWaitMs: Long = 2_000,
) : AfterSorting {
    /** A message to alert, with what its alert is made from. */
    private class Late(
        val message: StoredMessage,
        val saved: SavedMessage,
        val heard: Heard?,
    ) {
        val ref get() = message.ref
        val key get() = AlertKey.Row(message.ref, message.dateMs)
    }

    override suspend fun run(refs: Collection<MessageRef>?) {
        if (!phone.access.isReady()) return
        turn.withLock {
            if (inHand.hasUnsaved) inHand.awaitEmpty(unsavedWaitMs)
            due(refs).forEach { alert(it) }
        }
    }

    // Oldest first. Of two copies of one delivery only the first rings.
    private suspend fun due(refs: Collection<MessageRef>?): List<Late> {
        val window = phone.window(parts.alertFloor().now())
        val asked = refs?.toSet()
        val candidates =
            rows
                .unalerted(
                    window.sinceMs,
                    window.aboveId(MessageKind.SMS) ?: Long.MAX_VALUE,
                    window.aboveId(MessageKind.MMS) ?: Long.MAX_VALUE,
                ).filter { (asked == null || it in asked) && !inHand.holds(it) }
        if (candidates.isEmpty()) return emptyList()
        return read(candidates)
            .filter { isDue(it, window) }
            .sortedBy { listDateOf(it.dateMs, it.dateSentMs) }
            .distinctBy { deliveryOf(it) }
            .mapNotNull { unheard(it) }
    }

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

    // With no sent time two equal messages cannot be told from one delivered twice.
    private fun deliveryOf(message: StoredMessage): Any {
        val sent = message.dateSentMs?.takeIf { it > 0 } ?: return message.ref
        return listOf(message.sender, textOf(message), sent)
    }

    // What this process has heard it do already is only noted.
    private suspend fun unheard(message: StoredMessage): Late? {
        val heard = alerted.of(AlertKey.Row(message.ref, message.dateMs))
        if (heard == Heard.ON_CODES) rows.setAlerted(message.ref, message.dateMs)
        if (heard != null && heard != Heard.SILENT) return null
        val isSms = message.ref.kind == MessageKind.SMS
        val saved =
            SavedMessage(
                Kept.Row(message.ref),
                message.sender,
                textOf(message),
                message.subId,
                message.dateMs,
                message.dateSentMs.takeIf { isSms },
                AlertContent.TEXT,
            )
        return Late(message, saved, heard)
    }

    private suspend fun alert(late: Late) {
        if (isBlocked(late.saved)) return
        val hand = inHand.take()
        hand.savedAs(late.ref)
        val ended = CompletableDeferred<AlertEnd>()
        val alert = alertOf(late)
        val isTaken =
            receiving {
                val alerts = parts.messageAlerts()
                val done = { end: AlertEnd ->
                    ended.complete(end)
                    hand.release()
                }
                // Where this process does not know how it was alerted, one that still shows stays quiet.
                if (late.heard == Heard.SILENT) alerts.post(alert, done) else alerts.postMissed(alert, done)
            } != null
        if (!isTaken) {
            hand.release()
            return
        }
        if (withTimeoutOrNull(CONFIRM_MS) { ended.await() } == AlertEnd.SHOWING) {
            rows.setAlerted(late.ref, late.message.dateMs)
        }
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
