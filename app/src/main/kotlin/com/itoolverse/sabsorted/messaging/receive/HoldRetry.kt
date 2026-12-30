// Puts held messages into Android's store, each exactly once (DATA-19).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.hand.InHand

/** What this process remembers from one try to the next. */
class HoldMemory {
    /** Files that count as tried although that could not be written in them. */
    internal val tried = HashSet<String>()

    /** The file each row has answered for. One row answers for one file only. */
    internal val answered = HashMap<MessageRef, String>()

    companion object {
        /** The one for every try of this process. */
        val process = HoldMemory()
    }
}

/**
 * A file goes only when its row is in the store. It is marked as tried before the insert, and one so marked is
 * first looked for; in doubt it is inserted, as a double is better than a loss. After a death the next run finds:
 * - marked, not inserted: no row, so it is inserted;
 * - inserted: the row, by its exact arrival time;
 * - the row marked as seen, its alert not moved: the held alert is replaced if it still shows;
 * - the row's alert posted and not confirmed: the row unseen, which is alerted again under the same tag, or by
 *   the check for missed alerts once the file is gone.
 *
 * Opens no database. Its lock is its own: a delivery never waits for it.
 */
@Suppress("LongParameterList") // What trying one again needs.
class HoldRetry(
    private val parts: ReceiveParts,
    private val receiver: Receiver,
    private val inHand: InHand,
    private val notices: () -> HeldNotices,
    private val reader: PduReader,
    private val appVersion: Long,
    private val holdsRole: () -> Boolean,
    private val memory: HoldMemory = HoldMemory.process,
) {
    /** True when nothing is left that a later try could put in the store. Never on the main thread. */
    fun run(): Boolean = waitingSince() == null

    /** As [run]. The arrival time of the newest message still waiting, null when none is. */
    fun waitingSince(): Long? =
        synchronized(lock) {
            val held = receiving { parts.heldFiles() }
            val files = held?.let { receiving { it.list() } }
            // Not known what is held: as for one that has waited long.
            if (held == null || files == null) return 0
            if (files.isEmpty()) return null
            val mayWrite = receiving { holdsRole() } != false
            files
                // A copy comes after the message it is of, whose row it goes beside.
                .sortedBy { it.isCopy }
                .filter { file -> receiving { isLeft(file, held, mayWrite) } ?: true }
                .maxOfOrNull { it.message.arrivedAtMs }
        }

    private val HeldFile.isCopy get() = (message as? HeldMessage.RawSms)?.isCopy == true

    /** Tries one file. True when it waits for a later try. */
    private fun isLeft(
        file: HeldFile,
        held: HeldFiles,
        mayWrite: Boolean,
    ): Boolean {
        // What an earlier version of the app could not read is not tried again by that version.
        val isUpdated = appVersion > file.appVersion
        return when (val message = file.message) {
            is HeldMessage.Sms -> {
                !mayWrite || isLeftAfter(file, SmsEntry(message.sms, parts.receiveStore(), held), held)
            }

            is HeldMessage.RawSms -> {
                if (message.isCopy) {
                    if (mayWrite) moveBeside(file.id, message, held)
                    false
                } else {
                    isUpdated && isRawLeft(file, message, held, mayWrite)
                }
            }

            is HeldMessage.Notice -> {
                (message.isReadable || isUpdated) && isNoticeLeft(file, message, held, mayWrite)
            }
        }
    }

    private fun isRawLeft(
        file: HeldFile,
        raw: HeldMessage.RawSms,
        held: HeldFiles,
        mayWrite: Boolean,
    ): Boolean {
        val joined = join(raw)
        val sms = joined?.sms ?: return false
        val rest = HeldMessage.RawSms(raw.pdus, raw.format, raw.subId, raw.arrivedAtMs, isCopy = true)
        val entry = SmsEntry(sms, parts.receiveStore(), held, rest.takeIf { joined.isPartMissing })
        return !mayWrite || isLeftAfter(file, entry, held)
    }

    private fun isNoticeLeft(
        file: HeldFile,
        notice: HeldMessage.Notice,
        held: HeldFiles,
        mayWrite: Boolean,
    ): Boolean {
        val known = notices()
        // One that could be read when it was held, and cannot now, is tried again.
        val read = known.read(notice) ?: return notice.isReadable
        return !mayWrite || isLeftAfter(file, NoticeEntry(notice, read, known), held)
    }

    private fun join(raw: HeldMessage.RawSms): JoinedSms? =
        receiving { IncomingSms(raw.pdus, raw.format, raw.subId).join(reader, raw.arrivedAtMs) }

    // Its text was kept without it. It is never a message of its own.
    private fun moveBeside(
        id: String,
        raw: HeldMessage.RawSms,
        held: HeldFiles,
    ) {
        val sms = join(raw)?.sms ?: return
        val entry = SmsEntry(sms, parts.receiveStore(), held, raw)
        val row = entry.find().firstOrNull() ?: return
        if (entry.keepRest(row)) held.delete(id)
    }

    private fun isLeftAfter(
        file: HeldFile,
        entry: HeldEntry,
        held: HeldFiles,
    ): Boolean {
        // A delivery still in hand may be about to post the alert of this file.
        if (!file.isAlerted && inHand.hasUnsaved) return true
        val hand = inHand.take()
        var isPassedOn = false
        var isDone = false
        try {
            val row = rowFor(file, entry, held)
            if (row != null) {
                val ref = entry.ref(row)
                memory.answered[ref] = file.id
                hand.savedAs(ref)
                val isHeard = file.isAlerted || row.isSeen
                val isMarked = !isHeard || entry.setSeen(row)
                isPassedOn = moveAlert(file.id, entry.saved(row), isHeard, hand)
                // In this order: the file is the one place left to try from until the row has all it needs.
                isDone = isMarked && entry.keepRest(row) && held.delete(file.id)
            }
        } finally {
            if (!isPassedOn) hand.release()
        }
        return !isDone
    }

    /** The row of the file, found or made now; null when it is not known to be written. */
    private fun rowFor(
        file: HeldFile,
        entry: HeldEntry,
        held: HeldFiles,
    ): FoundRow? {
        val wasTried = file.isTried || file.id in memory.tried
        val isMarked = wasTried || held.markTried(file.id)
        if (!isMarked) memory.tried.add(file.id)
        val found =
            if (wasTried || !isMarked) {
                entry.find().firstOrNull { (memory.answered[entry.ref(it)] ?: file.id) == file.id }
            } else {
                null
            }
        return found ?: entry.insert()
    }

    /** True when [hand] went with an alert. A held alert that the person dismissed is not posted again. */
    private fun moveAlert(
        id: String,
        saved: SavedMessage,
        isHeard: Boolean,
        hand: Hand,
    ): Boolean {
        val held = AlertKey.Held(id)
        val isGone = isHeard && receiving { parts.messageAlerts().isShowing(held) } == false
        if (isGone) {
            receiver.follow((saved.kept as Kept.Row).ref)
        } else {
            receiver.alert(saved, hand, listOf(held), isHeard, isJustReceived = false)
        }
        return !isGone
    }

    private companion object {
        /** One for the process: two tries at once would insert twice. */
        val lock = Any()
    }
}
