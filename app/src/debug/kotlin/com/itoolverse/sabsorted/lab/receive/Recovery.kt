// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep

internal const val DAY_MILLIS = 86_400_000L
private const val MOST_SINGLE_ALERTS = 5

/** The value of a RECOVERED line. */
internal object Recovered {
    const val ROW_ALERTED = 1L
    const val HELD_INSERTED = 2L
    const val HELD_FOUND = 3L
    const val ROW_SEEN_WITHOUT_ALERT = 4L
    const val HELD_ALERTED = 5L
    const val ROW_SUMMARISED = 6L
    const val HELD_SUMMARISED = 7L
}

/** The value of an ERROR line of the receive path, apart from the command receiver's own. */
internal object ReceiveError {
    const val UNREADABLE_DELIVERY = 10L
    const val RECOVERY_STEP = 11L
}

private val running = Any()

/** What an earlier process left undone: kept messages first, then rows never alerted. */
@Suppress("LongParameterList")
class Recovery(
    private val store: SmsStore,
    private val held: HeldFiles,
    private val reserve: ReserveFile,
    private val alerts: LabAlerts,
    private val flags: LabFlags,
    private val log: LabLog,
    private val clock: () -> Long,
    private val floor: AlertFloor,
    private val inHand: InHand,
    private val isRoleHeld: () -> Boolean,
) {
    fun run() {
        synchronized(running) {
            val role = survive(isRoleHeld) == true
            // One row answers for one file only. No file goes until all have been tried: after a
            // death in between there is still a file for every row already found or inserted.
            val answered = mutableSetOf<Long>()
            val stored = mutableListOf<Pair<HoldPlace, HeldSms>>()
            listOf(held, reserve).forEach { place ->
                step {
                    place.complete().forEach { entry ->
                        step { if (retry(place, entry, role, answered)) stored += place to entry }
                    }
                }
            }
            stored.forEach { (place, entry) -> step { place.remove(entry) } }
            // Without the role the store holds another app's rows, which are not ours to alert.
            if (role) step(::missedAlerts)
            step(reserve::prepare)
        }
    }

    private fun step(work: () -> Unit) {
        if (survive(work) == null) log.note(LabStep.ERROR, value = ReceiveError.RECOVERY_STEP)
    }

    private fun retry(
        place: HoldPlace,
        listed: HeldSms,
        role: Boolean,
        answered: MutableSet<Long>,
    ): Boolean {
        val time = listed.sms.arrivedAt
        if (!inHand.claim(time)) return false
        try {
            // Read again: it may have moved on since it was listed.
            val entry = place.complete().firstOrNull { it.ref == listed.ref && it.sms.arrivedAt == time }
            val alerted = entry != null && (entry.alerted || alertHeld(place, entry))
            return entry != null && role && store(place, entry, alerted, answered)
        } finally {
            inHand.release(time)
        }
    }

    private fun alertHeld(
        place: HoldPlace,
        entry: HeldSms,
    ): Boolean {
        val repeat = survive { store.alertedRepeat(entry.sms, 0) } == true
        val tag = heldTag(entry.sms.arrivedAt)
        val posted = !repeat && alerts.post(tag, entry.sms)
        if (!repeat && !posted) return false
        survive { place.markAlerted(entry) }
        if (posted) {
            val how = if (alerts.onlyCounted(tag)) Recovered.HELD_SUMMARISED else Recovered.HELD_ALERTED
            log.note(LabStep.RECOVERED, entry.sms.arrivedAt, how)
        }
        return true
    }

    /** True once the message has a row of its own, and its file may go. */
    private fun store(
        place: HoldPlace,
        entry: HeldSms,
        alerted: Boolean,
        answered: MutableSet<Long>,
    ): Boolean {
        // Only a file marked as tried can already be a row. If the look fails, insert.
        val row = if (entry.tried) survive { store.find(entry.sms, answered) } ?: 0 else 0
        if (row > 0) {
            answered += row
            if (alerted) survive { store.markSeen(row) }
            log.note(LabStep.RECOVERED, row, Recovered.HELD_FOUND)
            return true
        }
        place.markTried(entry)
        val id = store.tryInsert(flags, entry.sms, alerted)
        if (id > 0) {
            answered += id
            log.note(LabStep.RECOVERED, id, Recovered.HELD_INSERTED)
        }
        return id > 0
    }

    private fun missedAlerts() {
        val now = clock()
        val since = maxOf(floor.ensure(now), now - DAY_MILLIS)
        val claimed = store.unseen().filter { inHand.claim(it.sms.arrivedAt) }
        try {
            // Another app's rows were alerted by it.
            val (theirs, ours) = claimed.filter { store.isUnseen(it.id) }.partition { it.anothers }
            theirs.forEach { markSeen(it, Recovered.ROW_SEEN_WITHOUT_ALERT) }
            val (due, old) = ours.partition { it.sms.arrivedAt >= since }
            old.forEach { markSeen(it, Recovered.ROW_SEEN_WITHOUT_ALERT) }
            alert(due)
        } finally {
            claimed.forEach { inHand.release(it.sms.arrivedAt) }
        }
    }

    /** More than a few give one summary, except that every code gets its own alert. */
    private fun alert(due: List<StoredSms>) {
        if (due.size <= MOST_SINGLE_ALERTS) {
            due.forEach(::alertRow)
            return
        }
        val (codes, others) = due.partition { looksLikeCode(it.sms.body) }
        codes.forEach(::alertRow)
        val keys = others.map { rowTag(it.id, it.sms.arrivedAt) }
        if (others.isNotEmpty() && survive { alerts.summary(keys) } == true) {
            others.forEach { markSeen(it, Recovered.ROW_SUMMARISED) }
        }
    }

    private fun alertRow(row: StoredSms) {
        val tag = rowTag(row.id, row.sms.arrivedAt)
        if (survive { store.alertedRepeat(row.sms, row.id) } == true) {
            markSeen(row, Recovered.ROW_SEEN_WITHOUT_ALERT)
        } else if (alerts.post(tag, row.sms)) {
            markSeen(row, if (alerts.onlyCounted(tag)) Recovered.ROW_SUMMARISED else Recovered.ROW_ALERTED)
        }
    }

    private fun markSeen(
        row: StoredSms,
        how: Long,
    ) {
        survive { store.markSeen(row.id) }
        log.note(LabStep.RECOVERED, row.id, how)
    }
}
