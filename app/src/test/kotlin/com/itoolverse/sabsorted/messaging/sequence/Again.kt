// "Try again", met by the success of the try before it, and how often a tap's text went.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import kotlin.concurrent.thread

// The success of the earlier try reaches the app while the new one is being made ready, and user.db does not
// take it then.
internal fun World.successOnTheWay(row: SendRow) {
    val addresses =
        phone.radio.handOvers
            .flatMap { it.sent }
            .filter { it.send == row.id } +
            phone.pictureSends.map { it.address }.filter { it.send == row.id }
    val last = addresses.maxOfOrNull { it.attempt } ?: return
    phone.atSims = {
        note("  the earlier try's success arrives")
        val wasUnreadable = phone.user.isUnreadable
        phone.user.isUnreadable = true
        // On a thread of its own, as a broadcast that arrives meanwhile: the app holds the report before it waits.
        thread {
            process.launchNow {
                addresses.filter { it.attempt == last }.forEach { send.sender.result(it, RESULT_ACCEPTED, null) }
            }
        }.join()
        phone.user.isUnreadable = wasUnreadable
        model.taps.filter { it.text == row.body }.forEach { tap ->
            tap.goneAt = timesGone(tap)
            tap.goneIn = process
        }
    }
}

/** How often the text of [tap] was given to Android to send. */
internal fun World.timesGone(tap: Tapped) =
    when (tap.way) {
        Way.PICTURE -> phone.pictureSends.count { tap.text in String(it.bytes) }
        else -> phone.radio.handOvers.count { it.parts.joinToString("") == tap.text }
    }
