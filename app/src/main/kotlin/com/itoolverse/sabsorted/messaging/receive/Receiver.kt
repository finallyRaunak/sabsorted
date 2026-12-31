// A received message: saved or held, then alerted, and only then anything else (DATA-16, DATA-19).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.AlertWay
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

/** What this process remembers from one message to the next. */
class ReceiveMemory(
    val arrivals: ArrivalClock,
    val deliveries: Deliveries,
    val unsettled: Unsettled = Unsettled(),
) {
    companion object {
        val process = ReceiveMemory(ArrivalClock.process, Deliveries.process)
    }
}

/** A delivery as it was read, with the time of arrival it was given. [joined] is null when that failed. */
internal class Arrived(
    val raw: IncomingSms,
    val joined: JoinedSms?,
    val atMs: Long,
)

/**
 * Runs on the thread of the broadcast and returns once the alert is posted. It takes no lock of the app's workers
 * and opens no database. Every step catches its own failure, and the message goes on.
 */
@Suppress("TooManyFunctions") // The steps of one message, and what the others who receive call.
class Receiver(
    private val parts: ReceiveParts,
    private val reader: PduReader,
    private val afterReceive: () -> AfterReceive,
    private val elapsed: () -> Long,
    internal val memory: ReceiveMemory = ReceiveMemory.process,
    private val checks: BoundedCheck = BoundedCheck(),
) {
    /** A delivery to the SMS app. It is counted, for the second announcement of the same message. */
    fun deliver(
        raw: IncomingSms,
        hand: Hand,
    ): Delivered {
        val arrived = read(raw)
        val key = receiving { memory.deliveries.keyOf(raw, arrived.joined?.sms) }
        val delivered = keep(arrived, hand, emptyList())
        if (key != null) {
            receiving {
                if (delivered.kept == Kept.Nowhere) {
                    memory.deliveries.lost(key, delivered.lastCopy)
                } else {
                    memory.deliveries.add(key)
                }
            }
        }
        return delivered
    }

    /**
     * Before the save of a message that arrived at [atMs]: a death after it, on the first message of all, must not
     * leave the next to set the floor past it. A floor that cannot be written stops nothing.
     */
    internal fun lowerFloor(atMs: Long) {
        receiving { parts.alertFloor().lowerTo(atMs) }
    }

    internal fun read(raw: IncomingSms): Arrived {
        val atMs = receiving { memory.arrivals.next() } ?: System.currentTimeMillis()
        return Arrived(raw, receiving { raw.join(reader, atMs) }, atMs)
    }

    /**
     * Saves or holds a message and posts its alert. [replaces]: the last copy an earlier try at this message
     * showed, taken over by what this one shows.
     */
    internal fun keep(
        arrived: Arrived,
        hand: Hand,
        replaces: List<AlertKey.LastCopy>,
    ): Delivered {
        lowerFloor(arrived.atMs)
        val saved = save(arrived, hand)
        return Delivered(saved.kept, alert(saved, hand, replaces))
    }

    /** What comes once a message is safe. [ref] is null for a held one. */
    internal fun follow(ref: MessageRef?) {
        receiving { afterReceive().run(ref) }
    }

    /**
     * Posts the alert of a message that was saved, held or given up, then starts what follows. Releases [hand]
     * once the alert is settled, or at once when none could be posted. Gives the keys of a last copy.
     * [replaces]: alerts of this message that go once its own shows. [isHeard]: the person was alerted of it
     * before, so it makes no sound. [isJustReceived]: false for one that was held for later.
     */
    fun alert(
        saved: SavedMessage,
        hand: Hand,
        replaces: List<AlertKey> = emptyList(),
        isHeard: Boolean = false,
        isJustReceived: Boolean = true,
    ): List<AlertKey.LastCopy> {
        var isHandedOver = false
        var lastCopy = emptyList<AlertKey.LastCopy>()
        try {
            // Before the alert, so that a death before it is found by the check for missed alerts.
            if (saved.kept != Kept.Nowhere) receiving { parts.alertFloor().lowerTo(saved.arrivedAtMs) }
            val judged = judge(saved, parts, checks).let { if (isHeard) it.quietened() else it }
            val earlier = replaces.firstNotNullOfOrNull { it as? AlertKey.LastCopy }
            val copyId = earlier?.id ?: UUID.randomUUID().toString()
            val received = if (isJustReceived) receiving { elapsed() } else null
            val alerts = receiving { alertsOf(saved, judged, received, copyId) }
            lastCopy = alerts.orEmpty().mapNotNull { it.key as? AlertKey.LastCopy }
            if (alerts != null) {
                memory.unsettled.post(sameAs(saved)) { isRepeat, settled ->
                    val repeated =
                        if (isRepeat) {
                            val quiet = judged.with(way = AlertWay.HOLD_BACK)
                            receiving { alertsOf(saved, quiet, received, copyId) }
                        } else {
                            null
                        }
                    if (!post(repeated ?: alerts, hand, replaces, settled)) {
                        receiving { hand.release() }
                        settled(false)
                    }
                }
                // Released by the alert, now or once the first copy's is settled.
                isHandedOver = true
            }
        } finally {
            if (!isHandedOver) receiving { hand.release() }
        }
        follow((saved.kept as? Kept.Row)?.ref)
        return lastCopy
    }

    private fun save(
        arrived: Arrived,
        hand: Hand,
    ): SavedMessage {
        val raw = arrived.raw
        val arrivedAtMs = arrived.atMs
        val joined = arrived.joined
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
            incomplete?.let { keepMissing(ref, sms.arrivedAtMs, it) }
            return Kept.Row(ref)
        }
        val fileId = receiving { parts.heldFiles().hold(HeldMessage.Sms(sms)) }
        // With no row to keep them beside, the parts are held on their own. They are all there is of the
        // message when its text could not be held.
        incomplete?.let { holdAsAlerted(it.asRaw(sms.arrivedAtMs, isCopy = fileId != null)) }
        return fileId?.let(Kept::InFile) ?: Kept.Nowhere
    }

    /** Keeps the delivery beside the row that lacks a part of it, and on its own when that fails. */
    internal fun keepMissing(
        ref: MessageRef,
        dateMs: Long,
        delivery: IncomingSms,
    ) {
        val raw = delivery.asRaw(dateMs, isCopy = true)
        val isBeside = receiving { parts.heldFiles().keepBeside(ref, dateMs, raw) } == true
        if (!isBeside) holdAsAlerted(raw)
    }

    // What could be read is alerted already, so the raw parts of the same message get no alert of their own.
    private fun holdAsAlerted(raw: HeldMessage) {
        receiving {
            val held = parts.heldFiles()
            held.hold(raw)?.let { held.markAlerted(it, true) }
        }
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

    // The test of a repeat in the receive steps, which needs the first copy to be marked: with no sent time two
    // equal messages cannot be told from one delivered twice.
    private fun sameAs(saved: SavedMessage): Any? {
        val sent = saved.sentAtMs?.takeIf { it > 0 }
        val isTold = sent == null || saved.body == null || saved.kept == Kept.Nowhere
        return if (isTold) null else listOf(saved.sender, saved.body, sent)
    }

    /**
     * True when every alert was taken, and [hand] is then released by the last to be settled. [settled] is then
     * told whether all of them are there, or are held back on purpose.
     */
    private fun post(
        alerts: List<NewAlert>,
        hand: Hand,
        replaces: List<AlertKey>,
        settled: (Boolean) -> Unit,
    ): Boolean {
        val open = AtomicInteger(alerts.size)
        val isThere = AtomicBoolean(true)
        val taken =
            alerts.map { alert ->
                val isSettled = AtomicBoolean()
                // A last copy takes the place of the earlier one by its tags; any other alert has a tag of its own.
                val old = if (alert.key is AlertKey.LastCopy) emptyList() else replaces
                val settle = { end: AlertEnd ->
                    if (isSettled.compareAndSet(false, true)) {
                        parts.removeReplaced(old, end)
                        if (end == AlertEnd.NOT_SHOWING || end == AlertEnd.NOT_ALLOWED) isThere.set(false)
                        if (open.decrementAndGet() == 0) {
                            // The next copy is posted before this hand lets go, so the process stays.
                            settled(isThere.get())
                            hand.release()
                        }
                    }
                }
                val post = {
                    receiving {
                        val alerting = parts.messageAlerts()
                        if (old.isEmpty()) {
                            alerting.post(alert, settle)
                        } else {
                            alerting.replace(old.first(), alert, settle)
                        }
                    }
                }
                (post() ?: post()) != null
            }
        return taken.all { it }
    }
}

// Only once the message's own alert is there, or is held back on purpose (DATA-19). The poster takes the
// first piece itself when the new alert shows.
private fun ReceiveParts.removeReplaced(
    old: List<AlertKey>,
    end: AlertEnd,
) {
    val gone =
        when (end) {
            AlertEnd.SHOWING, AlertEnd.COUNTED -> old.drop(1)
            AlertEnd.HELD_BACK -> old
            AlertEnd.NOT_SHOWING, AlertEnd.NOT_ALLOWED -> emptyList()
        }
    gone.forEach { key -> receiving { messageAlerts().remove(key) } }
}
