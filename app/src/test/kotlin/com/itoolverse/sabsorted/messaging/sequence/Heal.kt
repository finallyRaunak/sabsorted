// The end of a run: everything works again, one more start, and time for what waits to go on.

package com.itoolverse.sabsorted.messaging.sequence

import android.content.Intent

private const val ROUNDS = 6
private const val ROUND_MS = 16 * 60_000L

internal fun World.heal() {
    note("-- everything works again")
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
    repeat(ROUNDS) {
        entry { heldRetries.fromWorker() }
        var calls = 0
        while (phone.mms.fetches.size > model.answeredFetches.size && calls++ < 10) {
            answerFetch(Step(Kind.FETCH_ANSWER, 0, 0, 0), mustGive = true)
        }
        background { send.downloader.due() }
        answerFetch(Step(Kind.FETCH_ANSWER, 0, 0, 0), mustGive = true)
        time(ROUND_MS)
        background { send.results.settle() }
        storeChanged()
        open()
        look()
    }
}
