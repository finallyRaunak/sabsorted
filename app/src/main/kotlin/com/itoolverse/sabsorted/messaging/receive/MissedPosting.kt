// The alerts of the messages found owed (DATA-18, RECV-4).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.hand.InHand
import kotlin.coroutines.cancellation.CancellationException

private const val SUMMARY_ABOVE = 5

/** Judges what is owed an alert and hands it to the alerts, each delivery once. */
internal class MissedPosting(
    private val parts: ReceiveParts,
    private val inHand: InHand,
    private val sorted: suspend (Map<MessageRef, Long>) -> Map<MessageRef, SortedAs>,
    private val checks: BoundedCheck,
) {
    /** A message to alert, in hand from before it is judged until its alert is settled. */
    class Missed(
        val message: SavedMessage,
        val hand: Hand,
    ) {
        var judged = Judged()

        /** Other rows of this one delivery, in hand until its alert is settled. */
        var copies = emptyList<Missed>()

        // A check that did not come back may have missed a code, and a code gets its own alert.
        val isCode get() = judged.codes?.isProtected ?: (message.body != null)
    }

    // Oldest first, so that the newest sounds last. False when one could not be handed to the alerts.
    suspend fun alert(messages: List<SavedMessage>): Boolean {
        val owed =
            oneForEachDelivery(messages.sortedBy { listDateOf(it.arrivedAtMs, it.sentAtMs) }.map { it to take(it) })
        val says = rowsOf(owed)
        owed.forEach { judgeOne(it, says[(it.message.kept as? Kept.Row)?.ref]) }
        val loud = owed.filter { it.judged.way != AlertWay.HOLD_BACK }
        val counted = if (loud.size > SUMMARY_ABOVE) loud.filterNot { it.isCode } else emptyList()
        val standing = counted.mapNotNull { standing(it, parts) }
        val isCounted = standing.isEmpty() || count(standing)
        return (owed - counted.toSet()).map(::post).all { it } && isCounted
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
        val isCode = judged.codes?.isProtected == true || says?.isCode == true
        val quiet = if (says?.isSpam == true && !isCode) judged.quietened() else judged
        one.judged = if (says == null || isCode) quiet else quiet.with(mark = says.mark)
    }

    private suspend fun rowsOf(missed: List<Missed>): Map<MessageRef, SortedAs> {
        val dates = missed.mapNotNull { one -> datedRefOf(one.message) }.toMap()
        return if (dates.isEmpty()) emptyMap() else orNothing { sorted(dates) }.orEmpty()
    }

    private fun post(owed: Missed): Boolean {
        // One held back only gets its mark, which a row that has changed does not take.
        val one = if (owed.judged.way == AlertWay.HOLD_BACK) owed else standing(owed, parts) ?: return true
        val isTaken = receiving { parts.messageAlerts().postMissed(alertOf(one)) { settle(one, it) } } != null
        if (!isTaken) release(one)
        return isTaken
    }

    private fun count(counted: List<Missed>): Boolean {
        val isTaken =
            receiving {
                val keys = counted.map { alertOf(it) }.map { it.key to it.listDateMs }
                parts.messageAlerts().count(keys) { end -> counted.forEach { settle(it, end) } }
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

// [one], or another row of its delivery that is still owed an alert. Null when none is, and they are let go.
private fun standing(
    one: MissedPosting.Missed,
    parts: ReceiveParts,
): MissedPosting.Missed? {
    var at = one
    while (isChanged(at.message, parts)) {
        at.hand.release()
        val next = at.copies.firstOrNull()
        next?.judged = at.judged
        next?.copies = at.copies.drop(1)
        at = next ?: return null
    }
    return at
}

// Asked just before the post: a row can be gone, read or replaced while this check waited for the others.
// With no answer it is alerted.
private fun isChanged(
    message: SavedMessage,
    parts: ReceiveParts,
): Boolean {
    val ref = (message.kept as? Kept.Row)?.ref ?: return false
    val answer = receiving { parts.receiveStore().unseen(ref.kind, message.arrivedAtMs) }
    val rows = (answer as? StoreAnswer.Rows)?.value
    val isNotice = message.content == AlertContent.PICTURE_WAITING
    return rows?.none { it.ref == ref && it.dateMs == message.arrivedAtMs && it.isNotice == isNotice } == true
}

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
