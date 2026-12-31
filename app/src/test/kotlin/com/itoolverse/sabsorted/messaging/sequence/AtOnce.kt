// What a step with nothing in its way must have done by its end, not only by the end of the run.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.receive.HeldMessage

private const val LONGEST_UNDO_MS = 31_000L
private const val LONGEST_RETRY_MS = 32_000L
private const val GIVEN_UP_MS = 62_000L

/** The role is ours, the store takes, both databases answer and the process lives. */
internal fun World.isWell() =
    !phone.isDead &&
        phone.role &&
        !phone.tables.refuses &&
        listOf(phone.user, phone.derived).none { it.isUnreadable || it.held != null }

internal fun World.checkSorted(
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
internal fun World.smsSortedAtOnce(
    sms: Arrived,
    before: Set<MessageRef>,
) {
    if (!isWell()) return
    checkSorted(Seen(this).rowsOf(sms.body).map { it.ref } - before, "m${sms.n}")
}

/** The alerts that there are now of a message with these words: of its rows, and of those held. */
internal fun World.tagsNow(sms: Arrived): Set<String> {
    val seen = Seen(this)
    val rows = seen.rowsOf(sms.body).map(seen::tagOf)
    val held = seen.heldFiles.filter { (it.message as? HeldMessage.Sms)?.sms?.body == sms.body }.map { "HELD:${it.id}" }
    return (rows + held).toSet()
}

// ALERT-4, RECV-6, DATA-16: the alert is out when the delivery returns, whatever any database does. Receiving
// opens none. Only the tags that this delivery added are asked: a repeat of it adds none.
internal fun World.smsAlertedAtOnce(
    sms: Arrived,
    added: Set<String>,
) {
    // RECV-4: one message given twice has one alert, so a delivery that follows its own announcement owes none.
    if (added.isEmpty() || sms.mayBeBlocked || sms.isReversed) return
    look()
    val isRepeat = model.sms.count { it.body == sms.body } > 1
    val isHeard = added.any { isHeardOf(it) }
    if (sms.isCode) {
        if (!isHeard) throw Fault("2 code late", "m${sms.n}: $added")
    } else if (!sms.mayBeQuiet) {
        val isThere = isHeard || (isRepeat && added.any { it in phone.android.everListed })
        if (!isThere) throw Fault("2 not alerted at once", "m${sms.n}: $added")
    }
}

// Sounded, or counted by the summary: with many alerts up one is seen there. A code is only given up into it when
// the tray is full (ALERT-7, DATA-16).
internal fun World.isHeardOf(tag: String) = tag in phone.android.sounds || tag in model.counted

internal fun World.noticeAlertedAtOnce(noticed: Noticed) {
    look()
    if (noticed.mayBeBlocked || noticed.mayBeQuiet) return
    if (noticed.tags.none {
            isHeardOf(
                it,
            )
        }
    ) {
        throw Fault("2 notice not alerted at once", "m${noticed.n}: ${noticed.tags}")
    }
}

internal fun World.noticeAskedAtOnce(
    noticed: Noticed,
    before: Set<Long>,
) {
    if (!isWell() || noticed.mayBeBlocked || noticed.mayBeQuiet) return
    val asked = Seen(this).downloads.map { it.providerId }.toSet()
    val never =
        noticeRows(noticed.transactionId)
            .mapNotNull { it.number("_id") }
            .filter { it !in asked && it !in before }
    if (never.isNotEmpty()) throw Fault("6 notice not asked at once", "m${noticed.n}: $never")
}

/** After the server gave the picture for the last fetch of a notice. */
internal fun World.pictureDoneAtOnce(noticed: Noticed) {
    if (!isWell() || noticed.mayBeBlocked) return
    val there = Seen(this).inbox.filter { it.ref.kind == MessageKind.MMS && "m${noticed.n}." in it.body }
    if (there.isEmpty()) throw Fault("6 picture not stored at once", "m${noticed.n}")
    checkSorted(there.map { it.ref }, "picture m${noticed.n}")
}

private fun World.countBlind(
    taps: List<Tapped>,
    ms: Long,
) {
    val isBlind = phone.user.isUnreadable || phone.user.held != null
    taps.forEach {
        if (isBlind) {
            it.blindMs += ms
        } else if (it.blindMs > 0) {
            it.clearAfterMs += ms
        }
    }
}

private fun Tapped.isOverdue(ms: Long) =
    when {
        blindMs == 0L -> ms >= LONGEST_UNDO_MS
        blindMs < GIVEN_UP_MS -> clearAfterMs >= LONGEST_UNDO_MS + LONGEST_RETRY_MS
        else -> false
    }

// SEND-2 has the undo time; docs name nothing for a send whose time ends while user.db gives no answer. The app
// tries again after 2, 4, 8, 16 and 32 s and then leaves it to the next start: 62 s in all.
internal fun World.undoTimeIsOver(ms: Long) {
    val mine = model.taps.filter { it.way in listOf(Way.BOX, Way.PICTURE) && it.tappedIn === process && it.isDone }
    countBlind(mine, ms)
    if (!isWell()) return
    val due = mine.filter { it.isOverdue(ms) }
    if (due.isEmpty()) return
    val texts = due.map { it.text }
    // A picture message's text is in its row, and the send is of the chat.
    // A chat that another picture message was tapped in may hold that one's send: it is then left out.
    val others =
        model.taps
            .filter { it.way == Way.PICTURE && it !in due }
            .map { keyOf(it.chat) }
            .toSet()
    val pictureChats = due.filter { it.way == Way.PICTURE }.map { keyOf(it.chat) }.toSet() - others
    val still =
        Seen(this)
            .sends
            .filter { it.state == SendState.UNDO_WAIT }
            .filter { it.body in texts || (it.kind == MessageKind.MMS && it.chatKey in pictureChats) }
    if (still.isNotEmpty()) throw Fault("6 undo time over", still.joinToString { "${it.kind} ${it.body}" })
}
