// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep

private const val LOOK_BACK_MILLIS = 600_000L

/**
 * The deliveries this process saved or held, each still to be followed by its SMS_RECEIVED. They
 * are counted, so that two equal messages are two.
 */
class KeptDeliveries {
    private val counts = mutableMapOf<String, Int>()

    @Synchronized
    fun add(sms: IncomingSms) {
        counts.merge(key(sms), 1, Int::plus)
    }

    /** True if [sms] was kept here; that delivery is then used up. */
    @Synchronized
    fun take(sms: IncomingSms): Boolean {
        val key = key(sms)
        val count = counts[key] ?: return false
        if (count == 1) counts.remove(key) else counts[key] = count - 1
        return true
    }

    private fun key(sms: IncomingSms) = "${sms.sentAt},${sms.subId},${sms.sender.hashCode()},${sms.body.hashCode()}"
}

/**
 * The deliveries of this process that could keep nothing, each with the key of its last copy. The
 * second try posts under that key again, or takes that copy down once the message is kept.
 */
class LastCopies {
    private val copies = mutableListOf<Pair<IncomingSms, Long>>()

    @Synchronized
    fun add(
        sms: IncomingSms,
        key: Long,
    ) {
        copies += sms to key
    }

    /**
     * The key of the latest copy of this very message, which is then forgotten. Null without a sent
     * time: an equal message could not be told from this one, and a second copy is better than
     * taking down another's.
     */
    @Synchronized
    fun take(sms: IncomingSms): Long? {
        if (sms.sentAt == 0L) return null
        val at = copies.indexOfLast { sameDelivery(it.first, sms) }
        return if (at < 0) null else copies.removeAt(at).second
    }
}

private fun sameDelivery(
    kept: IncomingSms,
    sms: IncomingSms,
) = kept.sender == sms.sender && kept.body == sms.body && kept.sentAt == sms.sentAt && kept.subId == sms.subId

/**
 * SMS_RECEIVED follows SMS_DELIVER and carries the same message. If the delivery died before the
 * message was saved, this saves it. When in doubt it stores: a double is better than a loss.
 */
@Suppress("LongParameterList")
class SecondChance(
    private val store: SmsStore,
    private val held: HeldFiles,
    private val reserve: ReserveFile,
    private val handler: IncomingHandler,
    private val kept: KeptDeliveries,
    private val copies: LastCopies,
    /** Switches of its own, so that a second death can be armed beside the first. */
    private val secondFlags: LabFlags,
    private val log: LabLog,
    private val clock: () -> Long,
    private val isRoleHeld: () -> Boolean,
) {
    fun received(sms: IncomingSms) {
        val mine = kept.take(sms)
        val copy = if (mine) null else copies.take(sms)
        if (!mine && survive(isRoleHeld) != false) saveIfMissing(sms, copy)
        // Logged last: nothing is written to disk before the save.
        log.note(LabStep.SECOND_BROADCAST, value = if (mine) 1 else 0)
    }

    private fun saveIfMissing(
        sms: IncomingSms,
        copy: Long?,
    ) {
        survive { secondFlags.reached(KillPoint.BEFORE_SAVE) }
        // Without a sent time an equal message cannot be told from this one.
        if (sms.sentAt != 0L && isKept(sms)) return
        val time = handler.handle(sms, earlierCopy = copy)
        if (time > 0) log.note(LabStep.SAVED_LATE, time)
    }

    // The app's own places first: recovery writes the row before it deletes a kept message, so
    // looking in this order cannot miss it in both.
    private fun isKept(sms: IncomingSms): Boolean =
        survive { (held.complete() + reserve.complete()).any { sameDelivery(it.sms, sms) } } == true ||
            survive { store.arrivedSince(sms, clock() - LOOK_BACK_MILLIS) } == true
}
