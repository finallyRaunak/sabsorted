// Puts held messages into Android's store, each exactly once (DATA-19).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.hand.InHand

/**
 * A file goes only when its row is in the store. It is marked as tried before the insert, and one so marked is
 * first looked for; in doubt it is inserted, as a double is better than a loss. Once its row is there, that is
 * remembered and written in it, and it is never inserted again: a step that keeps failing adds no rows, and a
 * message the person deleted does not come back. After a death the next run finds:
 * - marked, not inserted: no row, so it is inserted;
 * - inserted: the row, by its exact arrival time;
 * - the row marked as seen, its alert not moved: the held alert is replaced if it still shows;
 * - the row's alert posted and not confirmed: the row unseen, which is alerted again under the same tag, or by
 *   the check for missed alerts once the file is gone.
 *
 * Opens no database. Its lock is its own: a delivery never waits for it.
 */
@Suppress("LongParameterList", "TooManyFunctions") // What trying one again needs, and its steps.
class HoldRetry(
    private val parts: ReceiveParts,
    private val receiver: Receiver,
    private val inHand: InHand,
    private val notices: () -> HeldNotices,
    private val reader: PduReader,
    private val appVersion: Long,
    private val access: SmsAccess,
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
            val isWhole = receiving { held.isListWhole() } == true
            // The role and the permission, without which the store gives no answer. No answer: not now.
            val mayWrite = files.isNotEmpty() && receiving { access.isReady() } == true
            val waiting =
                files
                    // A copy comes after the message it is of, whose row it goes beside.
                    .sortedBy { it.isCopy }
                    .filter { file -> receiving { isLeft(file, held, mayWrite) } ?: true }
                    .maxOfOrNull { it.message.arrivedAtMs }
            if (isWhole) waiting else waiting ?: 0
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
                    isRawLeft(file, message, held, mayWrite)
                }
            }

            is HeldMessage.Notice -> {
                val isDue = message.isReadable || isUpdated || file.isStored
                isDue && isNoticeLeft(file, message, held, mayWrite)
            }
        }
    }

    // With a part that can be read it does not wait for an update: it may be a code.
    private fun isRawLeft(
        file: HeldFile,
        raw: HeldMessage.RawSms,
        held: HeldFiles,
        mayWrite: Boolean,
    ): Boolean {
        val joined = join(raw)
        val sms = joined?.sms
        val isDue = appVersion > file.appVersion || joined?.isPartMissing == true || file.isStored
        if (sms == null || !isDue) return false
        val entry = SmsEntry(sms, parts.receiveStore(), held, rawParts(raw, joined.isPartMissing))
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

    private fun rawParts(
        raw: HeldMessage.RawSms,
        isPartMissing: Boolean,
    ) = RawParts(
        HeldMessage.RawSms(raw.pdus, raw.format, raw.subId, raw.arrivedAtMs, isCopy = true),
        raw.pdus.mapNotNull { pdu -> receiving { reader.read(pdu, raw.format) }?.sentAtMs?.takeIf { it > 0 } },
        isPartMissing,
    )

    // Its text was kept without it, so it is never a message of its own. It goes beside the row of that text,
    // and goes altogether once neither a row nor a held file has it: the person deleted the message.
    private fun moveBeside(
        id: String,
        raw: HeldMessage.RawSms,
        held: HeldFiles,
    ) {
        val sms = join(raw)?.sms ?: return
        val copy = rawParts(raw, isPartMissing = true)
        val rows = parts.receiveStore().rowsOfAnyText(sms, copy.sentTimes) ?: return
        val row = rows.firstOrNull()
        val isDone =
            if (row == null) {
                !isTextHeld(sms, copy.sentTimes, held)
            } else {
                held.keepBeside(MessageRef(MessageKind.SMS, row.id), row.dateMs, copy.copy)
            }
        if (isDone) held.delete(id)
    }

    private fun isTextHeld(
        sms: NewSms,
        sentTimes: List<Long>,
        held: HeldFiles,
    ): Boolean {
        val isThere =
            held.list().any {
                val other = (it.message as? HeldMessage.Sms)?.sms
                other != null &&
                    other.arrivedAtMs == sms.arrivedAtMs &&
                    other.sender == sms.sender &&
                    other.subId == sms.subId &&
                    (other.sentAtMs == sms.sentAtMs || other.sentAtMs in sentTimes)
            }
        return isThere || !held.isListWhole()
    }

    private fun isLeftAfter(
        file: HeldFile,
        entry: HeldEntry,
        held: HeldFiles,
    ): Boolean {
        val current = current(file, held) ?: return true
        val hand = inHand.take()
        var isPassedOn = false
        var isDone = false
        try {
            val isStored = current.isStored || current.id in memory.rows
            val found = if (isStored) storedRow(current, entry) else Found(rowFor(current, entry, held))
            val row = found.row
            if (row != null) {
                val ref = entry.ref(row)
                memory.rows[current.id] = HoldMemory.Row(ref, row.dateMs, current.isAlerted)
                if (!current.isStored) held.markStored(current.id)
                hand.savedAs(ref)
                // Tried, and never a reason to keep the file: the row then rings at most once more.
                if (current.isAlerted && !row.isSeen) entry.setSeen(row)
                val isHeard = current.isAlerted || row.isSeen || current.id in memory.moved
                isPassedOn = moveAlert(current.id, entry.saved(row), isHeard, hand)
                memory.moved.add(current.id)
                // In this order: the file is the one place left to try from until the row has all it needs.
                isDone = entry.keepRest(row) && held.delete(current.id)
            } else if (isStored) {
                isDone = dropWithoutRow(current.id, entry, held, found.isAnswer)
            }
        } finally {
            if (!isPassedOn) hand.release()
        }
        return !isDone
    }

    /** The file as it is now; null while a delivery still in hand may be about to post its alert. */
    private fun current(
        file: HeldFile,
        held: HeldFiles,
    ): HeldFile? =
        when {
            file.isAlerted -> file

            inHand.hasUnsaved -> null

            // Its delivery may have confirmed its alert since the files were listed.
            else -> held.list().firstOrNull { it.id == file.id }
        }

    private class Found(
        val row: FoundRow?,
        val isAnswer: Boolean = true,
    )

    /** The row of a file known to have one. Without an answer, the one this process knows, if it does. */
    private fun storedRow(
        file: HeldFile,
        entry: HeldEntry,
    ): Found {
        val known = memory.rows[file.id]
        val rows = entry.findStored()
        val row =
            if (rows == null) {
                known?.let { FoundRow(it.ref.id, it.dateMs, isSeen = false) }
            } else {
                rows.firstOrNull {
                    val ref = entry.ref(it)
                    if (known == null) !memory.isOfAnother(ref, file.id) else ref == known.ref
                }
            }
        return Found(row, isAnswer = rows != null)
    }

    /**
     * A file that has had its row, which is not to be seen. With an answer the person deleted the message, and
     * it does not come back. Without one the file goes if the row holds all of it.
     */
    private fun dropWithoutRow(
        id: String,
        entry: HeldEntry,
        held: HeldFiles,
        isAnswer: Boolean,
    ): Boolean {
        if (isAnswer) receiving { parts.messageAlerts().remove(AlertKey.Held(id)) }
        return (isAnswer || entry.isAllInRow) && held.delete(id)
    }

    /** The row of a file not yet known to have one, found or made now; null when it is not known to be written. */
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
                entry.find()?.firstOrNull { !memory.isOfAnother(entry.ref(it), file.id) }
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
