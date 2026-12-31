// One step carried out.

package com.itoolverse.sabsorted.messaging.sequence

import android.content.Intent
import com.itoolverse.sabsorted.messaging.mms.PICTURE_WORK
import com.itoolverse.sabsorted.messaging.receive.HELD_WORK
import com.itoolverse.sabsorted.messaging.receive.StartReason
import com.itoolverse.sabsorted.messaging.send.RESULT_WAIT_WORK

private const val MINUTE = 60_000L
private val WAITS = listOf(100L, 2_000L, 6_000L, 31_000L, 2 * MINUTE, 11 * MINUTE, 20 * MINUTE)

internal fun World.act(step: Step) {
    note("$step")
    phone.passes(1_000)
    if (step.die > 0) phone.dieAt = phone.points + step.die
    carryOut(step)
    phone.dieAt = if (phone.isDead) phone.dieAt else Int.MAX_VALUE
    if (phone.isDead) {
        note("  the process ended")
        model.deaths++
        restart()
        model.redeliver?.also { model.redeliver = null }?.invoke()
    }
}

@Suppress("CyclomaticComplexMethod") // One branch for each thing that can happen.
private fun World.carryOut(step: Step) {
    when (step.kind) {
        Kind.SMS -> smsArrives(step)
        Kind.ANNOUNCE -> lateAnnouncement(step)
        Kind.NOTICE -> noticeArrives(step)
        Kind.STORAGE -> storage()
        Kind.HELD_TRY -> heldJob()
        Kind.FETCH_ANSWER -> answerFetch(step)
        Kind.DOWNLOAD_JOB -> downloadJob()
        Kind.SEND -> sendFromBox(step)
        Kind.UNDO -> undo(step)
        Kind.TIME -> time(WAITS[step.a % WAITS.size])
        Kind.RETRY -> retry(step)
        Kind.RESULT -> smsResult(step)
        Kind.PICTURE -> sendPicture(step)
        Kind.PICTURE_RESULT -> pictureResult(step)
        Kind.ALERT_TAP -> alertTap(step)
        Kind.CALL_REPLY -> callReply(step)
        Kind.ROLE -> roleToggle()
        Kind.RULE -> rule(step)
        Kind.CLOCK_SET -> clockSet(step)
        Kind.OPEN -> open()
        Kind.DATABASE -> database(step)
        Kind.RESTART -> restart()
        Kind.REBOOT -> reboot()
        Kind.STORE_CHANGED -> storeChanged()
        Kind.WAIT_JOB -> waitJob()
        Kind.LEAVE -> leave()
    }
}

private fun World.storage() {
    phone.tables.refuses = !phone.tables.refuses
    note("  store refuses ${phone.tables.refuses}")
    if (phone.tables.refuses) model.sms.filter { !it.isTaken }.forEach { it.wasRefused = true }
}

internal fun World.time(ms: Long) {
    phone.passes(ms)
    entry { passes(ms) }
    undoTimeIsOver(ms)
}

private fun World.clockSet(step: Step) {
    val by = (step.a % 7 - 3) * MINUTE
    phone.now += by
    note("  clock set by ${by / MINUTE} min")
    background { events.on(Intent.ACTION_TIME_CHANGED, null) }
}

internal fun World.open() {
    val isReadable = !phone.user.isUnreadable && phone.user.held == null
    if (background { start.run(StartReason.APP_OPENED) } && isReadable) rulesAreSure()
}

// The start has brought the file up to user.db: from here on a saved rule holds, whatever the file says.
private fun World.rulesAreSure() {
    Mark.entries.forEach { mark -> model.saved.getValue(mark).forEach { model.sure += "$mark $it" } }
}

private fun World.database(step: Step) {
    val gate = if (step.a % 3 == 0) phone.derived else phone.user
    note("  ${if (step.a % 3 == 0) "derived" else "user"} ${step.b % 3}")
    when (step.b % 3) {
        0 -> gate.isUnreadable = !gate.isUnreadable
        1 -> gate.hold()
        else -> gate.release().also { entry { } }
    }
}

internal fun World.reboot() {
    phone.boot++
    phone.radio.boot++
    phone.mms.boot++
    phone.android.clear()
    phone.radio.elapsed = 0
    phone.mms.elapsed = 0
    restart()
    background { events.on(Intent.ACTION_BOOT_COMPLETED, null) }
}

internal fun World.storeChanged() {
    background {
        data.sync.onStoreChanged()
        data.writerLock.withLock { data.cleaner.run() }
    }
}

private fun World.leave() {
    note("  leaves the app")
    background {
        send.sender.leftTheApp()
        send.pictureSender.leftTheApp()
    }
}

// Android runs a job only where one is waiting.
internal fun World.heldJob() {
    if (HELD_WORK in phone.work.jobs) entry { heldRetries.fromWorker() }
}

internal fun World.downloadJob() {
    if (PICTURE_WORK in phone.work.jobs) background { send.downloader.due() }
}

internal fun World.waitJob() {
    if (RESULT_WAIT_WORK in phone.work.jobs) background { send.results.settle() }
}
