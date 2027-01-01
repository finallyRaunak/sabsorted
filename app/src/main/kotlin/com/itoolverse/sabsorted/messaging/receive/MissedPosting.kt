// The alerts of the messages found owed (DATA-18, RECV-4).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.UnseenRow
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.isHeardByItself
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.parser.AlertChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

private const val SUMMARY_ABOVE = 5

private val reads = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Judges what is owed an alert and hands it to the alerts, each delivery once. */
@Suppress("TooManyFunctions") // One small step each, over the same messages.
internal class MissedPosting(
    private val parts: ReceiveParts,
    private val inHand: InHand,
    private val sorted: suspend (Map<MessageRef, Long>) -> Map<MessageRef, SortedAs>,
    private val checks: BoundedCheck,
    /** How long the people of the picture messages are waited for. */
    private val readWaitMs: Long,
) {
    /** A message to alert, in hand from before it is judged until its alert is settled. */
    class Missed(
        var message: SavedMessage,
        val hand: Hand,
    ) {
        var judged = Judged()

        /** Its row, once sorted, says it is a code. */
        var isSortedCode = false

        /** Other rows of this one delivery, in hand until its alert is settled. */
        var copies = emptyList<Missed>()

        // A check that did not come back may have missed a code, and a code gets its own alert.
        val isCode get() = isSortedCode || judged.codes?.isProtected ?: (message.body != null)
    }

    /**
     * Oldest first, so that the newest sounds last. False when one could not be handed to the alerts. A message
     * whose chat is still unread gets it from [whole], after those that need no read are posted.
     */
    suspend fun alert(
        messages: List<SavedMessage>,
        whole: suspend (List<SavedMessage>) -> List<SavedMessage>,
    ): Boolean {
        val owed =
            oneForEachDelivery(messages.sortedBy { listDateOf(it.arrivedAtMs, it.sentAtMs) }.map { it to take(it) })
        // Each leaves this as it is handed on; whatever ends the check early lets the rest go.
        val pending = owed.toMutableSet()
        try {
            return alert(owed, pending, whole)
        } finally {
            pending.forEach(::release)
        }
    }

    private suspend fun alert(
        owed: List<Missed>,
        pending: MutableSet<Missed>,
        whole: suspend (List<SavedMessage>) -> List<SavedMessage>,
    ): Boolean {
        val says = rowsOf(owed)
        owed.forEach { judgeOne(it, says[(it.message.kept as? Kept.Row)?.ref]) }
        val alerting = owed.filter { it.judged.way != AlertWay.HOLD_BACK }
        val many = if (alerting.size > SUMMARY_ABOVE) alerting.filterNot { it.isCode } else emptyList()
        // The codes first: none waits for what is read of the others.
        val (unread, ready) = owed.partition { it.message.chat != null }
        val isPosted = postAll(ready - many.toSet(), pending)
        readChats(unread, says, whole)
        // One that the read has turned into a code, or held back, goes as it would have gone alone.
        val counted = many.filter { it.judged.way != AlertWay.HOLD_BACK && !it.isCode }
        val isReadPosted = postAll(unread - counted.toSet(), pending)
        val standing = stillOwed(counted, parts)
        pending.removeAll(counted.toSet())
        val isCounted = standing.isEmpty() || count(standing)
        return isPosted && isReadPosted && isCounted
    }

    // Each is tried, also after one that could not be handed over.
    private fun postAll(
        messages: List<Missed>,
        pending: MutableSet<Missed>,
    ): Boolean =
        messages
            .map {
                pending.remove(it)
                post(it)
            }.all { it }

    // Judged anew, as a muted group is only now known. With no answer in time each stays as it was judged, and
    // so may sound. The read is left behind then, as a query of the store does not end when told to.
    private suspend fun readChats(
        unread: List<Missed>,
        says: Map<MessageRef, SortedAs>,
        whole: suspend (List<SavedMessage>) -> List<SavedMessage>,
    ) {
        if (unread.isEmpty()) return
        val messages = unread.map { it.message }
        val reading = reads.async { orNothing { whole(messages) } }
        val read = withTimeoutOrNull(readWaitMs) { reading.await() } ?: return
        unread.zip(read).forEach { (one, message) ->
            one.message = message
            judgeOne(one, says[(message.kept as? Kept.Row)?.ref])
        }
    }

    private fun take(message: SavedMessage): Hand {
        val hand = inHand.take()
        (message.kept as? Kept.Row)?.let { hand.savedAs(it.ref) }
        return hand
    }

    // RECV-4: the same delivery in two rows rings once. With no sent time they cannot be told from two.
    private fun oneForEachDelivery(messages: List<Pair<SavedMessage, Hand>>): List<Missed> =
        messages
            .map { (message, hand) -> Missed(message, hand) }
            .groupBy { deliveryOf(it.message) }
            .values
            .map { copies -> copies.first().also { it.copies = copies.drop(1) } }

    private fun deliveryOf(message: SavedMessage): Any {
        val sent = message.sentAtMs?.takeIf { it > 0 }
        val isToldApart = sent == null || message.body == null || message.kept !is Kept.Row
        return if (isToldApart) message else listOf(message.sender, message.body, sent)
    }

    private fun judgeOne(
        one: Missed,
        says: SortedAs?,
    ) {
        val judged = judge(one.message, parts, checks)
        one.isSortedCode = says?.isCode == true
        val isCode = judged.codes?.isProtected == true || one.isSortedCode
        val quiet = if (says?.isSpam == true && !isCode) judged.quietened() else judged
        one.judged =
            when {
                says == null -> {
                    quiet
                }

                !isCode -> {
                    quiet.with(mark = says.mark)
                }

                // The text of a downloaded picture message is not seen here: its row's word is enough to sound.
                says.isCode && quiet.way != AlertWay.HOLD_BACK -> {
                    quiet.with(way = AlertWay.SOUND, channel = AlertChannel.CODES)
                }

                else -> {
                    quiet
                }
            }
    }

    private suspend fun rowsOf(missed: List<Missed>): Map<MessageRef, SortedAs> {
        val dates = missed.mapNotNull { one -> datedRefOf(one.message) }.toMap()
        return if (dates.isEmpty()) emptyMap() else orNothing { sorted(dates) }.orEmpty()
    }

    private fun post(owed: Missed): Boolean {
        // One held back only gets its mark, which a row that has changed does not take.
        val isHeldBack = owed.judged.way == AlertWay.HOLD_BACK
        val one = if (isHeldBack) owed else standing(owed) { rowsFrom(parts, it.ref(), it.arrivedAtMs) } ?: return true
        val isTaken = receiving { parts.messageAlerts().postMissed(alertOf(one)) { settle(one, it) } } != null
        if (!isTaken) release(one)
        return isTaken
    }

    private fun count(counted: List<Missed>): Boolean {
        val isTaken =
            receiving {
                val alerts = counted.map(::alertOf)
                val keys = alerts.map { it.key to it.listDateMs }
                val silent = alerts.filterNot { it.isHeardByItself }.map { it.key }.toSet()
                parts.messageAlerts().count(keys, silent) { end -> counted.forEach { settle(it, end) } }
            } != null
        if (!isTaken) counted.forEach(::release)
        return isTaken
    }

    // The other rows of a delivery are held back once its alert is there, which marks them. Else they stay.
    private fun settle(
        one: Missed,
        end: AlertEnd,
    ) {
        val isThere = end == AlertEnd.SHOWING || end == AlertEnd.COUNTED || end == AlertEnd.HELD_BACK
        one.copies.forEach { copy ->
            copy.judged = one.judged.with(way = AlertWay.HOLD_BACK)
            if (isThere) post(copy) else copy.hand.release()
        }
        one.hand.release()
    }

    private fun release(one: Missed) {
        one.copies.forEach { it.hand.release() }
        one.hand.release()
    }
}

// Those to be counted, with one read of the store for each kind and not one each.
private fun stillOwed(
    counted: List<MissedPosting.Missed>,
    parts: ReceiveParts,
): List<MissedPosting.Missed> {
    val withRows = (counted + counted.flatMap { it.copies }).map { it.message }.filter { it.kept is Kept.Row }
    val rows =
        withRows.groupBy { it.ref().kind }.mapValues { (_, ofKind) ->
            val first = ofKind.minBy { it.arrivedAtMs }
            rowsFrom(parts, first.ref(), first.arrivedAtMs)
        }
    return counted.mapNotNull { one -> standing(one) { rows[it.ref().kind] } }
}

// The unseen rows of the kind of [ref], from [sinceMs] on. Null with no answer.
private fun rowsFrom(
    parts: ReceiveParts,
    ref: MessageRef,
    sinceMs: Long,
): List<UnseenRow>? {
    val answer = receiving { parts.receiveStore().unseen(ref.kind, sinceMs) }
    return (answer as? StoreAnswer.Rows)?.value
}

// [one], or another row of its delivery that is still owed an alert. Null when none is, and they are let go.
// [rows] gives what the store holds now, for one that has a row; null with no answer, and then it is alerted.
private fun standing(
    one: MissedPosting.Missed,
    rows: (SavedMessage) -> List<UnseenRow>?,
): MissedPosting.Missed? {
    var at = one
    while (at.message.kept is Kept.Row && isChanged(at.message, rows(at.message))) {
        at.hand.release()
        val next = at.copies.firstOrNull()
        next?.judged = at.judged
        next?.copies = at.copies.drop(1)
        at = next ?: return null
    }
    return at
}

// A row can be gone, read or replaced while this check waited for the others.
private fun isChanged(
    message: SavedMessage,
    rows: List<UnseenRow>?,
): Boolean {
    val isNotice = message.content == AlertContent.PICTURE_WAITING
    val ref = message.ref()
    return rows?.none { it.ref == ref && it.dateMs == message.arrivedAtMs && it.isNotice == isNotice } == true
}

// Only of a message that has its row.
private fun SavedMessage.ref() = (kept as Kept.Row).ref

private fun alertOf(one: MissedPosting.Missed) = alertsOf(one.message, one.judged, null, "").single()

private fun datedRefOf(message: SavedMessage) = (message.kept as? Kept.Row)?.let { it.ref to message.arrivedAtMs }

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
