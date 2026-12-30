// A received message: saved or held, then alerted, and only then anything else (DATA-16, DATA-19).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.parser.MessageSorter
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** What receiving needs. Each is asked for inside the step that uses it, so that one that fails stops no other. */
interface ReceiveParts {
    fun receiveStore(): ReceiveStore

    fun heldFiles(): HeldFiles

    fun alertFloor(): AlertFloor

    fun alertStateFile(): AlertStateFile

    fun messageAlerts(): MessageAlerts

    fun messageSorter(): MessageSorter

    fun numberFormatter(): NumberFormatter
}

/**
 * Runs on the thread of the broadcast and returns once the alert is posted. It takes no lock of the app's workers
 * and opens no database. Every step catches its own failure, and the message goes on.
 */
class Receiver(
    private val parts: ReceiveParts,
    private val reader: PduReader,
    private val afterReceive: () -> AfterReceive,
    private val elapsed: () -> Long,
    private val arrivals: ArrivalClock = ArrivalClock.process,
    private val checks: BoundedCheck = BoundedCheck(),
) {
    fun deliver(
        raw: IncomingSms,
        hand: Hand,
    ) {
        val arrivedAtMs = receiving { arrivals.next() } ?: System.currentTimeMillis()
        alert(save(raw, arrivedAtMs, hand), hand)
    }

    /**
     * Posts the alert of a message that was saved, held or given up, then starts what follows. Releases [hand]
     * once the alert is settled, or at once when none could be posted.
     */
    fun alert(
        saved: SavedMessage,
        hand: Hand,
    ) {
        var isHandedOver = false
        try {
            // Before the alert, so that a death before it is found by the check for missed alerts.
            if (saved.kept != Kept.Nowhere) receiving { parts.alertFloor().lowerTo(saved.arrivedAtMs) }
            val judged = judge(saved, parts, checks)
            val alerts = receiving { alertsOf(saved, judged, receiving { elapsed() }, UUID.randomUUID().toString()) }
            isHandedOver = alerts != null && post(alerts, hand)
        } finally {
            if (!isHandedOver) receiving { hand.release() }
        }
        receiving { afterReceive().run((saved.kept as? Kept.Row)?.ref) }
    }

    private fun save(
        raw: IncomingSms,
        arrivedAtMs: Long,
        hand: Hand,
    ): SavedMessage {
        val joined = receiving { raw.join(reader, arrivedAtMs) }
        val sms = joined?.sms ?: return holdUnreadable(raw, arrivedAtMs)
        val kept = saveOrHold(sms, raw.takeIf { joined.isPartMissing }, hand)
        val content = if (kept == Kept.Nowhere) AlertContent.LAST_COPY else AlertContent.TEXT
        return SavedMessage(kept, sms.sender, sms.body, sms.subId, arrivedAtMs, sms.sentAtMs, content)
    }

    /** [incomplete]: the delivery, when a part of it could not be read. */
    private fun saveOrHold(
        sms: NewSms,
        incomplete: IncomingSms?,
        hand: Hand,
    ): Kept {
        val id = receiving { parts.receiveStore().insert(sms) } ?: 0
        if (id > 0) {
            val ref = MessageRef(MessageKind.SMS, id)
            receiving { hand.savedAs(ref) }
            incomplete?.let {
                receiving {
                    parts.heldFiles().keepBeside(
                        ref,
                        sms.arrivedAtMs,
                        it.asRaw(sms.arrivedAtMs),
                    )
                }
            }
            return Kept.Row(ref)
        }
        val fileId = receiving { parts.heldFiles().hold(HeldMessage.Sms(sms)) }
        // With no row to keep them beside, the parts are held on their own, as already alerted.
        incomplete?.let {
            receiving {
                val held = parts.heldFiles()
                held.hold(it.asRaw(sms.arrivedAtMs))?.let { rawId -> held.markAlerted(rawId, true) }
            }
        }
        return fileId?.let(Kept::InFile) ?: Kept.Nowhere
    }

    private fun holdUnreadable(
        raw: IncomingSms,
        arrivedAtMs: Long,
    ): SavedMessage {
        val fileId = receiving { parts.heldFiles().hold(raw.asRaw(arrivedAtMs)) }
        val kept = fileId?.let(Kept::InFile) ?: Kept.Nowhere
        val content = if (fileId == null) AlertContent.NOT_KEPT_UNREADABLE else AlertContent.UNREADABLE
        return SavedMessage(kept, null, null, raw.subId, arrivedAtMs, null, content)
    }

    /** True when every alert was taken, and [hand] is then released by the last to be settled. */
    private fun post(
        alerts: List<NewAlert>,
        hand: Hand,
    ): Boolean {
        val open = AtomicInteger(alerts.size)
        val taken =
            alerts.map { alert ->
                val isSettled = AtomicBoolean()
                val post = {
                    receiving {
                        parts.messageAlerts().post(alert) {
                            if (isSettled.compareAndSet(false, true) && open.decrementAndGet() == 0) hand.release()
                        }
                    }
                }
                (post() ?: post()) != null
            }
        return taken.all { it }
    }
}
