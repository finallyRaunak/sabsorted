// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCrash
import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep

private const val CODE_DISTANCE = 40
private const val ALERT_CHARS = 1_024
private const val NANOS_PER_MICRO = 1_000

/** One SMS, its parts joined. [arrivedAt] is given by [IncomingHandler]. */
class IncomingSms(
    val sender: String,
    val body: String,
    val arrivedAt: Long,
    val sentAt: Long,
    val subId: Int,
) {
    fun arrivedAt(time: Long) = IncomingSms(sender, body, time, sentAt, subId)

    override fun toString() = "IncomingSms(arrivedAt=$arrivedAt)"
}

/** The arrival times of the messages this process is working on, so that no one else takes them up. */
class InHand {
    private val times = mutableSetOf<Long>()

    @Synchronized
    fun claim(time: Long): Boolean = times.add(time)

    @Synchronized
    fun release(time: Long) {
        times.remove(time)
    }
}

/** Never the same time twice: now, or the next millisecond not yet given. */
class ArrivalTimes {
    private val given = mutableSetOf<Long>()

    @Synchronized
    fun next(now: Long): Long {
        var time = now
        while (!given.add(time)) time++
        return time
    }
}

/** Runs [block], or gives null if it failed. A crash that was asked for is let through. */
internal fun <T> survive(block: () -> T): T? = runCatching(block).onFailure { if (it is LabCrash) throw it }.getOrNull()

/** A line of the log, which must never stop the work: the disk may be full. */
internal fun LabLog.note(
    step: LabStep,
    id: Long = 0,
    value: Long = 0,
) {
    survive { add(LabArea.RECEIVE, step, id, value) }
}

/** A stand-in for the parser: 4 to 8 digits near "OTP". */
internal fun looksLikeCode(body: String): Boolean {
    val words = Regex("OTP", RegexOption.IGNORE_CASE).findAll(body).map { it.range }.toList()
    return Regex("(?<![0-9])[0-9]{4,8}(?![0-9])").findAll(body).any { digits ->
        words.any {
            maxOf(digits.range.first - it.last, it.first - digits.range.last) <= CODE_DISTANCE
        }
    }
}

/** [text] in pieces of at most [limit] characters, none cut inside a code point. */
internal fun splitForAlerts(
    text: String,
    limit: Int = ALERT_CHARS,
): List<String> {
    val pieces = mutableListOf<String>()
    var start = 0
    do {
        var end = minOf(start + limit, text.length)
        if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        pieces += text.substring(start, end)
        start = end
    } while (start < text.length)
    return pieces
}

internal fun rowTag(
    id: Long,
    arrivedAt: Long,
) = "SMS:$id:$arrivedAt"

internal fun heldTag(arrivedAt: Long) = "HELD:$arrivedAt"

private fun channelOf(sms: IncomingSms) =
    if (survive { looksLikeCode(sms.body) } == true) LabChannel.CODES else LabChannel.OTHER

internal fun LabAlerts.post(
    tag: String,
    sms: IncomingSms,
): Boolean = survive { post(tag, sms.sender, sms.body, channelOf(sms)) } == true

internal fun LabAlerts.postLater(
    tag: String,
    sms: IncomingSms,
    settled: (Boolean) -> Unit,
) {
    survive { postLater(tag, sms.sender, sms.body, channelOf(sms), settled) }
}

/** The insert, or 0 when the store or the experiment refuses it. */
internal fun SmsStore.tryInsert(
    flags: LabFlags,
    sms: IncomingSms,
    seen: Boolean,
): Long = survive { if (flags.refuseStore) 0L else insert(sms, seen) } ?: 0

/**
 * The receive path. The store write comes first: before it nothing is read from or written to
 * disk but the experiment's own switches.
 */
@Suppress("LongParameterList")
class IncomingHandler(
    private val store: SmsStore,
    private val held: HeldFiles,
    private val reserve: ReserveFile,
    private val alerts: LabAlerts,
    private val flags: LabFlags,
    private val log: LabLog,
    private val clock: () -> Long,
    private val floor: AlertFloor,
    private val inHand: InHand,
    private val arrivals: ArrivalTimes,
    private val nanos: () -> Long = System::nanoTime,
) {
    /**
     * The arrival time of the message once saved or held, or 0 when neither took it.
     *
     * [earlierCopy] is the key of the last copy an earlier try at this message showed: a new one
     * replaces it, and once the message is kept and alerted it is taken down. [copied] is told the
     * key when this try shows a last copy.
     */
    fun handle(
        sms: IncomingSms,
        earlierCopy: Long? = null,
        copied: (Long) -> Unit = {},
    ): Long {
        val entry = nanos()
        val message = sms.arrivedAt(arrivals.next(clock()))
        inHand.claim(message.arrivedAt)
        val claim = Claim(message.arrivedAt, earlierCopy, copied)
        return try {
            if (receive(message, entry, claim)) message.arrivedAt else 0
        } finally {
            if (!claim.handedOn) inHand.release(message.arrivedAt)
        }
    }

    /** Once handed on to an alert's confirmation, that releases the message and [handle] does not. */
    private class Claim(
        val time: Long,
        val earlierCopy: Long?,
        val copied: (Long) -> Unit,
    ) {
        var handedOn = false
    }

    private fun receive(
        sms: IncomingSms,
        entry: Long,
        claim: Claim,
    ): Boolean {
        kill(KillPoint.BEFORE_SAVE)
        val id = store.tryInsert(flags, sms, seen = false)
        val micros = (nanos() - entry) / NANOS_PER_MICRO
        log.note(LabStep.RECEIVED, sms.arrivedAt, sms.body.length.toLong())
        if (id <= 0) return refused(sms, entry, micros, claim)
        saved(sms, id, entry, micros, claim)
        return true
    }

    private fun saved(
        sms: IncomingSms,
        id: Long,
        entry: Long,
        micros: Long,
        claim: Claim,
    ) {
        log.note(LabStep.SAVED, id, micros)
        // Before any death can follow: a floor first written by recovery would silence this message.
        survive { floor.ensure(sms.arrivedAt) }
        kill(KillPoint.AFTER_SAVE)
        announce(sms, rowTag(id, sms.arrivedAt), id, entry, claim) {
            val marked = survive { store.markSeen(id) } == true
            log.note(LabStep.SEEN_SET, id, if (marked) 1 else 0)
        }
    }

    /**
     * Runs [settled] once the alert is settled: showing, or held back on purpose. For a message that
     * is no code that may be later and on another thread.
     */
    private fun announce(
        sms: IncomingSms,
        tag: String,
        id: Long,
        entry: Long,
        claim: Claim,
        settled: () -> Unit,
    ) {
        val repeat = survive { store.alertedRepeat(sms, id) } == true
        kill(KillPoint.BEFORE_ALERT)
        if (repeat) {
            kill(KillPoint.AFTER_ALERT)
            settled()
            return
        }
        claim.handedOn = true
        alerts.postLater(tag, sms) { shown ->
            try {
                if (shown) {
                    log.note(LabStep.ALERTED, id, (nanos() - entry) / NANOS_PER_MICRO)
                    kill(KillPoint.AFTER_ALERT)
                    settled()
                    // Only now that the message's own alert shows.
                    claim.earlierCopy?.let { survive { alerts.removeLastCopy(it, splitForAlerts(sms.body).size) } }
                }
            } finally {
                inHand.release(claim.time)
            }
        }
    }

    private fun refused(
        sms: IncomingSms,
        entry: Long,
        micros: Long,
        claim: Claim,
    ): Boolean {
        log.note(LabStep.SAVE_REFUSED, sms.arrivedAt, micros)
        kill(KillPoint.DURING_REFUSAL)
        val place = hold(sms)
        if (place == null) {
            lastCopy(sms, claim)
            return false
        }
        survive { floor.ensure(sms.arrivedAt) }
        kill(KillPoint.AFTER_SAVE)
        announce(sms, heldTag(sms.arrivedAt), 0, entry, claim) {
            survive {
                place.complete().firstOrNull { it.sms.arrivedAt == sms.arrivedAt }?.let { place.markAlerted(it) }
            }
        }
        return true
    }

    /** Where the message is now kept, or null. */
    private fun hold(sms: IncomingSms): HoldPlace? =
        if (survive { !flags.refuseFile && held.write(sms) } == true) {
            log.note(LabStep.HELD, sms.arrivedAt)
            held
        } else if (survive { !flags.refuseReserve && reserve.put(sms) } == true) {
            log.note(LabStep.RESERVED, sms.arrivedAt)
            reserve
        } else {
            null
        }

    private fun lastCopy(
        sms: IncomingSms,
        claim: Claim,
    ) {
        val pieces = splitForAlerts(sms.body)
        val key = claim.earlierCopy ?: sms.arrivedAt
        val shown = survive { alerts.lastCopy(key, sms.sender, pieces) } == true
        // Also when not confirmed: some pieces may show all the same.
        claim.copied(key)
        log.note(LabStep.LAST_COPY, key, if (shown) pieces.size.toLong() else 0)
    }

    private fun kill(point: KillPoint) {
        survive { flags.reached(point) }
    }
}
