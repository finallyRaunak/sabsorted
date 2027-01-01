// The end of a run: everything works again, one more start, and time for what waits to go on.

package com.itoolverse.sabsorted.messaging.sequence

import android.content.Intent
import com.itoolverse.sabsorted.backup.run.RunReason
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.SendState

private const val ROUNDS = 6
private const val ROUND_MS = 16 * 60_000L

internal fun World.heal() {
    note("-- everything works again")
    if (phone.tables.refuses) storeWorksAgain()
    phone.tables.refuses = false
    phone.user.isUnreadable = false
    phone.derived.isUnreadable = false
    phone.user.release()
    phone.derived.release()
    entry { }
    if (!phone.role) roleToggle()
    restart()
    background { events.on(Intent.ACTION_BOOT_COMPLETED, null) }
    model.sms.forEach {
        firstDelivery(it)
        secondAnnouncement(it)
    }
    var round = 0
    while (round++ < ROUNDS && (round <= 2 || isWaitingStill())) {
        heldJob()
        var calls = 0
        while (phone.mms.fetches.size > model.answeredFetches.size && calls++ < 10) {
            answerFetch(Step(Kind.FETCH_ANSWER, 0, 0, 0), mustGive = true)
        }
        downloadJob()
        answerFetch(Step(Kind.FETCH_ANSWER, 0, 0, 0), mustGive = true)
        time(ROUND_MS)
        waitJob()
        storeChanged()
        open()
        long?.let { longJobs() }
        // The weekly backup comes sooner or later, and clears what a run that ended left.
        if (round == 1) long?.let { background { long!!.runner.run(RunReason.WEEKLY) } }
        look()
    }
}

private fun World.isStillWaiting(): Boolean {
    val seen = Seen(this)
    return seen.held.isNotEmpty() ||
        seen.sends.any { it.state == SendState.UNDO_WAIT || it.state == SendState.SENDING } ||
        seen.downloads.any {
            it.state == DownloadState.MMS_WAITING || it.state == DownloadState.MMS_DOWNLOADING
        }
}

private fun World.isWaitingStill() = isStillWaiting() || (long != null && isLongWaiting())
