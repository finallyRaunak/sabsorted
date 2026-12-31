// What a step with nothing in its way must have done by its end, not only by the end of the run.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SendState

private const val LONGEST_UNDO_MS = 31_000L

/** The role is ours, the store takes, both databases answer and the process lives. */
internal fun World.isWell() =
    !phone.isDead &&
        phone.role &&
        !phone.tables.refuses &&
        listOf(phone.user, phone.derived).none { it.isUnreadable || it.held != null }

private fun World.checkSorted(
    refs: List<MessageRef>,
    what: String,
) {
    val lacking =
        refs.filter { ref ->
            process.databases.derivedNow { it.dao().rowsAt(ref.kind, listOf(ref.id)) }.isEmpty()
        }
    if (lacking.isNotEmpty()) throw Fault("6 not sorted at once", "$what: $lacking")
}

/** [before]: the rows with these words that were there already. One saved while nothing could sort it waits. */
internal fun World.smsDoneAtOnce(
    sms: Arrived,
    before: Set<MessageRef>,
) {
    if (!isWell()) return
    checkSorted(Seen(this).rowsOf(sms.body).map { it.ref } - before, "m${sms.n}")
}

internal fun World.noticeDoneAtOnce(
    noticed: Noticed,
    before: Set<Long>,
) {
    if (!isWell() || noticed.sender in model.everBlocked || noticed.sender in model.everMuted) return
    val asked = Seen(this).downloads.map { it.providerId }.toSet()
    val never =
        noticeRows(
            noticed.transactionId,
        ).mapNotNull { it.number("_id") }.filter { it !in asked && it !in before }
    if (never.isNotEmpty()) throw Fault("6 notice not asked at once", "m${noticed.n}: $never")
}

/** After the server gave the picture for the last fetch of a notice. */
internal fun World.pictureDoneAtOnce(noticed: Noticed) {
    if (!isWell() || noticed.sender in model.everBlocked) return
    val there = Seen(this).inbox.filter { it.ref.kind == MessageKind.MMS && "m${noticed.n}." in it.body }
    if (there.isEmpty()) throw Fault("6 picture not stored at once", "m${noticed.n}")
    checkSorted(there.map { it.ref }, "picture m${noticed.n}")
}

/** A message tapped in this process, after the longest time to undo it, is no longer waiting for that. */
internal fun World.undoTimeIsOver(ms: Long) {
    if (!isWell() || ms < LONGEST_UNDO_MS) return
    val mine =
        model.taps
            .filter { it.way == Way.BOX && it.tappedIn === process && it.isDone }
            // One whose time ended while the database was not to be had waits for the next start.
            .filter { it.troublesAtTap == model.troubles }
            .map { it.text }
    val still = Seen(this).sends.filter { it.state == SendState.UNDO_WAIT && it.body in mine }
    if (still.isNotEmpty()) throw Fault("6 undo time over", still.joinToString { "${it.body}" })
}
