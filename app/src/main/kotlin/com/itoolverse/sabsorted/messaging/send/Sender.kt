package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.UUID

private const val STEP = "sending"

/**
 * The send steps. A message goes to Android at most once, and only by a tap or by the undo timer of the process
 * that took the tap; its state is saved first. All of it runs under [lock], which comes before every other lock.
 */
@Suppress("LongParameterList", "TooManyFunctions") // Each is one thing from outside, or one act.
class Sender(
    databases: DatabaseAccess,
    private val store: SendStore,
    messages: MessageStore,
    private val port: SmsPort,
    private val access: SmsAccess,
    private val results: ResultRecorder,
    private val choices: suspend () -> SendChoices,
    private val timer: UndoTimer,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher,
    notes: DraftNotes,
    private val draftKeys: DraftKeys,
    internal val lock: Mutex = Mutex(),
    internal val departures: Departures = Departures(),
    ownNumbers: suspend () -> OwnNumbers = { OwnNumbers() },
    /** Removes the files a send of a picture message names. */
    deleteFiles: (SendRow) -> Unit = {},
) : Sending {
    private val records = SendRecords(databases)
    private val rows = StoreRows(store, records, messages)
    private val sendLock = SendLock(lock, io)
    private val storeDrafts = StoreDrafts(store, records, notes, draftKeys)
    val drafts =
        Drafts(databases, records, storeDrafts, DraftMoves(records, storeDrafts, draftKeys, clock), sendLock, clock)
    val sims = SimChoice(records, port, choices, io)
    private val undoing = Undo(records, rows, drafts)
    private val handOver = HandOver(records, store, port, access, results, choices, clock)
    private val batch = Batch(records, rows, handOver, undoing)
    private val retrying = Retry(records, rows, handOver, results)
    private val recovery = SendRecovery(records, rows, store, messages)
    private val forgetting = Forgetting(records, messages, ownNumbers, deleteFiles)
    private val owner = UUID.randomUUID().toString()

    /** The country that the recipients of a message on [subId] are read with. Null when it cannot be told. */
    internal suspend fun countryOfSim(subId: Int): String? = draftKeys.countryOfSim(subId)

    val replies: ReplySends =
        SenderReplies(
            records,
            rows,
            batch,
            store,
            sendLock,
            owner,
            outgoing = { reply, dateMs ->
                outgoing(reply.chatKey, reply.recipients.distinct(), reply.body, reply.subId, dateMs)
            },
            nextDateMs = ::nextDateMs,
        )

    private val undoWaits = UndoWaits(records, undoing, batch, port, timer, choices, sendLock, departures)
    private var lastDateMs = 0L

    /** What a tap saw, taken before it waits for the lock. */
    private class Tap(
        val draftMark: Long,
        val seen: Long,
        val leaves: Long,
    )

    /**
     * Sends the draft of [chatKey], which must have been saved. The screen empties its box at the tap itself, not
     * when this returns; what it does with each answer is written beside [BoxText]. [seen] is that of the draft
     * the box shows. [tappedAt] is [Drafts.boxRead] taken at the tap, which the emptied box has as its seen once
     * the draft was taken: what is given back to it later is greater, and so is put before what has been typed
     * since. [tappedLeaves] is [leaves] taken at the same tap: should the app be left after it, what would wait
     * for undo goes back to the box, however much later this is called.
     */
    @Suppress("LongParameterList") // One for each thing the screen knows at the tap.
    suspend fun fromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        seen: Long,
        tappedAt: Long,
        tappedLeaves: Long,
    ): SendStart {
        val tap = Tap(tappedAt, seen, tappedLeaves)
        return locked { startFromBox(chatKey, recipients.distinct(), subId, tap) }
    }

    /** How often the app has gone off screen: a tap takes it at once, and hands it on with the send. */
    fun leaves() = departures.now()

    /**
     * Another try of a message that failed or may not have gone. [seenAttempt] is the attempt the person saw when
     * tapping: nothing is done when the send has moved on. True when Android was called.
     */
    suspend fun retry(
        sendId: Long,
        subId: Int?,
        seenAttempt: Int,
    ): Boolean =
        locked {
            val isHanded = retrying.run(sendId, subId, seenAttempt, undoWaits.operations)
            // A SIM named for another try is the person's choice for the chat.
            if (isHanded && subId != null) records.send(sendId)?.let { sims.remember(it.chatKey, subId) }
            isHanded
        }

    /**
     * Before the message at [ref] whose print is [exactPrint] is deleted for good: ends its sends. After
     * [Forgotten.FORGOTTEN] the caller has the alerts of sends looked at.
     */
    suspend fun forget(
        ref: MessageRef,
        exactPrint: String,
    ): Forgotten = locked { forgetting.run(ref, exactPrint) }

    /** True when the text is back in the box. */
    suspend fun undo(sendId: Long): Boolean = undoWaits.undo(sendId)

    /** The whole app went off screen: nothing that still waits is sent. */
    suspend fun leftTheApp() {
        departures.count()
        giveBackLeft()
    }

    /** What waited when the app was left, as [Departures] has counted, goes back to the box. */
    suspend fun giveBackLeft() = undoWaits.giveBackLeft()

    suspend fun timeUp(sendId: Long) = undoWaits.timeUp(sendId)

    override suspend fun reply(reply: Reply): ReplyEnd =
        when (replies.send(reply, replies.stamp()).end) {
            Replied.HANDED_ON, Replied.PARTLY -> ReplyEnd.HANDED_ON
            Replied.KEPT -> ReplyEnd.KEPT
            Replied.LOST -> ReplyEnd.LOST
        }

    override suspend fun simFor(chatKey: String): SimAnswer = sims.forChat(chatKey)

    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) {
        results.result(address, code, error)
        drafts.removeSent()
    }

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) = results.delivery(address, status)

    override suspend fun recover() {
        locked { recovery.run(undoWaits.operations) }
        withContext(io) { Step.running(STEP) { results.settle() } }
        drafts.removeSent()
    }

    private suspend fun <T> locked(work: suspend () -> T): T = sendLock.locked(work)

    // Later than the one before, so that no two messages of this process share a date.
    // Also asked without the send lock, by a reply that is noted before anything is waited for.
    private fun nextDateMs() = synchronized(this) { maxOf(clock(), lastDateMs + 1).also { lastDateMs = it } }

    private fun outgoing(
        chatKey: String,
        recipients: List<String>,
        body: String,
        subId: Int?,
        dateMs: Long = nextDateMs(),
    ) = Outgoing(
        chatKey,
        recipients,
        body,
        subId,
        port.sims()?.firstOrNull { it.subId == subId }?.slot,
        dateMs,
    )

    private suspend fun startFromBox(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        tap: Tap,
    ): SendStart =
        when {
            !access.isReady() -> SendStart.NoRole
            recipients.isEmpty() -> SendStart.NoDraft
            else -> sendDraft(chatKey, recipients, subId, tap)
        }

    private suspend fun sendDraft(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        tap: Tap,
    ): SendStart {
        val dateMs = nextDateMs()
        val refusal =
            when {
                drafts.isNewerThan(chatKey, tap.seen) -> SendStart.DraftChanged

                // Noted first: a draft of another app that was copied into this one must not show again.
                !drafts.sending(chatKey, dateMs) -> SendStart.NotSaved

                else -> null
            }
        return refusal ?: takeDraft(chatKey, recipients, subId, tap, dateMs)
    }

    private suspend fun takeDraft(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
        tap: Tap,
        dateMs: Long,
    ): SendStart {
        val took =
            records.takeDraft(chatKey, owner) { body -> outgoing(chatKey, recipients, body, subId, dateMs) }
        return when (took) {
            is Took.Nothing -> {
                took.why
            }

            is Took.Sends -> {
                drafts.taken(chatKey, tap.draftMark)
                sims.remember(chatKey, subId)
                begin(took.sends, tap)
            }
        }
    }

    /** Writes the rows of a send from the box, then waits or hands over. */
    private suspend fun begin(
        sends: List<SendRow>,
        tap: Tap,
    ): SendStart {
        val isWritten = batch.addRows(sends)
        val undoMs = undoWaits.undoMs()
        return when {
            !isWritten -> batch.giveBackOrFail(sends)
            undoMs > 0 -> undoWaits.start(sends, undoMs, tap.leaves)
            else -> batch.handAll(sends)
        }
    }
}
