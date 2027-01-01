// Sending a picture message, to one person or to a group. The law is that of an SMS (see Sender): the state is
// saved first, a message goes to Android only by a tap or by the undo timer of the process that took the tap, and
// all of it runs under the one send lock. What takes long, making pictures smaller, is done before, under no lock.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.hand.Step
import com.itoolverse.sabsorted.messaging.send.SendLock
import com.itoolverse.sabsorted.messaging.send.SendRecords
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.Sim
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

private const val STEP = "sending-picture"
private const val UNREAD_UNDO_MS = 3_000L
private const val MILLIS_IN_SECOND = 1_000L
private const val PDU_PREFIX = "p"
private const val ID_LENGTH = 16

@Suppress("TooManyFunctions") // Each is one act, or one step of one.
class PictureSender(
    private val parts: PictureSendParts,
) {
    private val records = SendRecords(parts.databases)
    private val rows = PictureRows(parts.store, parts.databases, parts.files)
    private val drafts = parts.sender.drafts
    private val handOver =
        PictureHandOver(
            records,
            parts.store,
            parts.files,
            parts.port,
            parts.sendPort,
            parts.access,
            parts.results,
            parts.clock,
        )
    private val retrying = PictureRetry(parts, records, rows, handOver)
    private val waits =
        PictureWaiting(parts, records, rows, handOver, SendLock(parts.sender.lock, parts.io), ::timeUp)
    private val recovery = PictureRecovery(records, rows, parts.store, parts.files, waits::takeBack)
    private val owner = UUID.randomUUID().toString()

    private var lastChoices: PictureChoices? = null

    private class Tap(
        val draftMark: Long,
        val seen: Long,
        val leaves: Long,
    )

    /** What a tap is about to send, made before the lock is taken. */
    private class Prepared(
        val draft: DraftRow,
        val to: List<String>,
        val sim: Sim,
        val transactionId: String,
        val file: String,
        /** What the encoded message says, and so what the row does: a picture message's date is in seconds. */
        val dateSeconds: Long,
    )

    /**
     * Sends the draft of [chatKey], text and files, which must have been saved. [seen], [tappedAt] and
     * [tappedLeaves] are as for [Sender.fromBox], and so is what a screen does with the answer.
     * [asGroup] is null to go by the setting. [isListConfirmed]: the person has said that [recipients] holds only
     * others, after [PictureRefusal.OwnNumberUnknown] or [PictureRefusal.OwnNumberUnclear].
     */
    @Suppress("LongParameterList") // One for each thing the screen knows at the tap.
    suspend fun fromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        seen: Long,
        tappedAt: Long,
        tappedLeaves: Long,
        asGroup: Boolean? = null,
        isListConfirmed: Boolean = false,
    ): PictureStart {
        val tap = Tap(tappedAt, seen, tappedLeaves)
        return withContext(parts.io) {
            Step.running(STEP) {
                val draft = records.read { it.draft(chatKey) }
                val choices = choices()
                val group = asGroup ?: choices?.isGroupAsPicture
                when {
                    !parts.access.isReady() -> {
                        PictureStart.NoRole
                    }

                    draft == null || (draft.body.isBlank() && draft.attachmentFiles == null) -> {
                        PictureStart.NoDraft
                    }

                    group == null -> {
                        PictureStart.NotSaved
                    }

                    else -> {
                        val hasFiles = draft.attachmentFiles != null
                        val asked = Asked(recipients, hasFiles, group, subId, isListConfirmed)
                        prepareAndSend(draft, asked, choices?.limitKb, tap)
                    }
                }
            }
        }
    }

    @Suppress("ReturnCount") // Each thing that stops it before anything is saved.
    private suspend fun prepareAndSend(
        draft: DraftRow,
        asked: Asked,
        limitKb: Int?,
        tap: Tap,
    ): PictureStart {
        val sims = parts.port.sims() ?: return refused(PictureRefusal.SimUnknown)
        val sim = sims.firstOrNull { it.subId == asked.subId } ?: return refused(PictureRefusal.SimGone)
        val limits = parts.limits.of(sim.subId)
        val to =
            when (val plan = plan(asked, limits)) {
                is SendPlan.Sms -> return PictureStart.UseSms(plan.to, tap.leaves)
                is SendPlan.Refused -> return refused(plan.reason)
                is SendPlan.Picture -> plan.to
            }
        val transactionId =
            "T" +
                UUID
                    .randomUUID()
                    .toString()
                    .filter { it != '-' }
                    .take(ID_LENGTH)
        val attached = attachmentsOf(draft.attachmentFiles)
        val dateSeconds = parts.clock() / MILLIS_IN_SECOND
        val made =
            parts.composer.compose(transactionId, to, draft.body, attached, limits.withLimit(limitKb), dateSeconds)
        if (made is Composition.Refused) return refused(made.reason)
        val file = parts.files.newName(PDU_PREFIX)
        return try {
            if (parts.files.write(file, (made as Composition.Made).pdu)) {
                locked { commit(Prepared(draft, to, sim, transactionId, file, dateSeconds), tap) }
            } else {
                PictureStart.NotSaved
            }
        } finally {
            parts.files.made(file)
        }
    }

    // Each number is read with the country of its SIM, as set by hand or else by the SIM.
    private suspend fun plan(
        asked: Asked,
        limits: PictureLimits,
    ): SendPlan {
        val own = orNull { parts.ownNumbers() }
        val countries =
            (own?.keys.orEmpty() + asked.subId)
                .mapNotNull { subId -> orNull { parts.sender.countryOfSim(subId) }?.let { subId to it } }
                .toMap()
        return planSend(asked, limits, own, countries) { address, country ->
            personKey(parts.formatter, address, country)
        }
    }

    private fun refused(reason: PictureRefusal) = PictureStart.Refused(reason)

    /** Step 1: the send takes the draft's place in one transaction. Without it the encoded message goes. */
    private suspend fun commit(
        prepared: Prepared,
        tap: Tap,
    ): PictureStart {
        val chatKey = prepared.draft.chatKey
        val send = row(prepared)
        val refusal =
            when {
                send == null -> PictureStart.NotSaved

                drafts.isNewerThan(chatKey, tap.seen) -> PictureStart.DraftChanged

                // Noted first: a draft of another app that was copied into this one must not show again.
                !drafts.sending(chatKey, send.messageDateMs) -> PictureStart.NotSaved

                else -> take(prepared.draft, send)
            }
        if (send == null || refusal != null) {
            parts.files.delete(prepared.file)
            return refusal ?: PictureStart.NotSaved
        }
        drafts.taken(chatKey, tap.draftMark)
        send.simSubId?.let { parts.sender.sims.remember(chatKey, it) }
        return waits.begin(send, tap.leaves, lastChoices?.undoMs ?: UNREAD_UNDO_MS)
    }

    /** Null when [send] took the place of the draft, which must be [made] still. */
    private suspend fun take(
        made: DraftRow,
        send: SendRow,
    ): PictureStart? {
        var refusal: PictureStart = PictureStart.NotSaved
        val isTaken =
            records.change { dao ->
                val draft = dao.draft(made.chatKey)
                if (draft == null) refusal = PictureStart.NoDraft
                // Changed while the pictures were made smaller: what was made is not what the box holds.
                val isSame =
                    draft != null && draft.body == made.body && draft.attachmentFiles == made.attachmentFiles
                if (!isSame) return@change null
                dao.deleteDraft(made.chatKey)
                dao.create(send, owner)
            } != null
        return refusal.takeUnless { isTaken }
    }

    /** The send as it is saved, its prints made of the row that the store will be given. */
    private fun row(prepared: Prepared): SendRow? {
        val id = newId()
        val dateMs = prepared.dateSeconds * MILLIS_IN_SECOND
        val unsaved =
            SendRow(
                id = id,
                operationId = newId(),
                chatKey = prepared.draft.chatKey,
                recipient = prepared.to.joinToString("\n"),
                kind = MessageKind.MMS,
                fingerprint = "",
                exactPrint = "",
                body = prepared.draft.body,
                attachmentFiles = prepared.draft.attachmentFiles,
                transactionId = prepared.transactionId,
                messageDateMs = dateMs,
                simSlot = prepared.sim.slot,
                simSubId = prepared.sim.subId,
                state = SendState.UNDO_WAIT,
                pduFile = prepared.file,
            )
        return rows.message(unsaved)?.let { unsaved.printed(asStored(it, dateMs)) }
    }

    /** True when the message is back in the box. */
    suspend fun undo(sendId: Long): Boolean = locked { waits.undo(sendId) }

    /** The whole app went off screen: nothing that still waits is sent. */
    suspend fun leftTheApp() {
        parts.sender.departures.count()
        giveBackLeft()
    }

    /** What waited when the app was left, as `Departures` has counted, goes back to the box. */
    suspend fun giveBackLeft() {
        locked { waits.takeBackLeft() }
    }

    suspend fun timeUp(sendId: Long): Unit = locked { waits.timeUp(sendId) }

    /**
     * Another try of a message that failed or may not have gone, on [subId] or the SIM it was on. [seenAttempt]
     * is the attempt the person saw when tapping: nothing is done when the send has moved on.
     */
    suspend fun retry(
        sendId: Long,
        subId: Int?,
        seenAttempt: Int,
    ): PictureStart =
        locked {
            val start = retrying.run(sendId, subId, seenAttempt, waits.ids, choices()?.limitKb)
            // A SIM named for another try is the person's choice for the chat.
            if (start is PictureStart.HandedOver && subId != null) {
                records.send(sendId)?.let { parts.sender.sims.remember(it.chatKey, subId) }
            }
            start
        }

    /** At each start: settles what an ended process left, and hands nothing over. */
    suspend fun recover() {
        locked { recovery.run(waits.ids) }
    }

    // Settings that cannot be read must not take the undo time away, nor change how a group is written to.
    private suspend fun choices(): PictureChoices? =
        (orNull { parts.choices() } ?: lastChoices).also { lastChoices = it }

    private suspend fun <T> locked(work: suspend () -> T): T =
        withContext(parts.io) {
            Step.running(STEP) { parts.sender.lock.withLock { withContext(NonCancellable) { work() } } }
        }
}
