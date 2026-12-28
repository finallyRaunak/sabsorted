// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.KillKind
import com.itoolverse.sabsorted.lab.LabCrash
import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.testLog
import java.io.File

internal const val NOW = 1_800_000_000_000L
internal const val DAY = 86_400_000L

internal fun sms(
    body: String = "made up text",
    sender: String = "AX-DEMOCO-S",
    sentAt: Long = NOW - 5_000,
    arrivedAt: Long = 0,
) = IncomingSms(sender, body, arrivedAt, sentAt, subId = 1)

internal class Row(
    val id: Long,
    val sms: IncomingSms,
    var seen: Boolean,
    var read: Boolean = false,
    /** Saved by another app while it was the SMS app. */
    var anothers: Boolean = false,
)

/** Android's store. [refusal] stands for its answer to an insert it does not take. */
internal class FakeStore : SmsStore {
    val rows = mutableListOf<Row>()
    var refusal: (() -> Long?)? = null
    var lookUpFails = false

    override fun arrivedSince(
        sms: IncomingSms,
        since: Long,
    ): Boolean {
        check(!lookUpFails) { "no look" }
        return rows.any {
            it.sms.sender == sms.sender && it.sms.body == sms.body && it.sms.sentAt == sms.sentAt &&
                it.sms.subId == sms.subId && it.sms.arrivedAt >= since
        }
    }

    override fun insert(
        sms: IncomingSms,
        seen: Boolean,
    ): Long = refusal?.invoke() ?: (rows.size + 1L).also { rows += Row(it, sms, seen) }

    override fun markSeen(id: Long): Boolean = rows.firstOrNull { it.id == id }?.also { it.seen = true } != null

    override fun markUnseen(
        id: Long,
        arrivedAt: Long,
    ) {
        rows.filter { it.id == id && it.sms.arrivedAt == arrivedAt && !it.read }.forEach { it.seen = false }
    }

    override fun markUnseenArrived(arrivedAt: Long) {
        rows.filter { it.sms.arrivedAt == arrivedAt && !it.read }.forEach { it.seen = false }
    }

    override fun find(
        sms: IncomingSms,
        except: Set<Long>,
    ): Long =
        rows
            .firstOrNull {
                it.id !in except && it.sms.sender == sms.sender && it.sms.body == sms.body &&
                    it.sms.arrivedAt == sms.arrivedAt &&
                    it.sms.sentAt == sms.sentAt && it.sms.subId == sms.subId
            }?.id ?: 0

    override fun unseen(): List<StoredSms> =
        rows.filter { !it.seen && !it.read }.map { StoredSms(it.id, it.sms, it.anothers) }

    override fun savedByUs(): Boolean {
        check(!lookUpFails) { "no look" }
        return rows.any { !it.anothers }
    }

    override fun isUnseen(id: Long): Boolean = rows.any { it.id == id && !it.seen && !it.read }

    override fun alertedRepeat(
        sms: IncomingSms,
        id: Long,
    ): Boolean =
        sms.sentAt != 0L &&
            rows.any {
                it.id != id && it.seen && it.sms.sender == sms.sender && it.sms.body == sms.body &&
                    it.sms.sentAt == sms.sentAt
            }
}

internal class Post(
    val tag: String,
    val text: String,
    val channel: LabChannel,
)

internal class FakeAlerts : LabAlerts {
    val posts = mutableListOf<Post>()
    val summaries = mutableListOf<Int>()
    val lastCopies = mutableListOf<List<String>>()
    var allowed = true

    /** The last copies still showing, by their key. */
    val copies = mutableMapOf<Long, List<String>>()

    /** When set, the confirmation of a message's alert waits here, as on a device's own thread. */
    var waiting: MutableList<() -> Unit>? = null

    /** The alerts a person would see: a later post under a tag replaces the earlier one. */
    val shownTags get() = posts.map { it.tag }.toSet()

    override fun post(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
    ): Boolean = allowed.also { if (it) posts += Post(tag, text, channel) }

    override fun postLater(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
        settled: (Boolean) -> Unit,
    ) {
        val shown = post(tag, sender, text, channel)
        waiting?.add { settled(shown) } ?: settled(shown)
    }

    override fun summary(keys: List<String>): Boolean = allowed.also { if (it) summaries += keys.size }

    override fun lastCopy(
        key: Long,
        sender: String,
        pieces: List<String>,
    ): Boolean =
        allowed.also {
            if (it) {
                lastCopies += listOf(pieces)
                copies[key] = pieces
            }
        }

    override fun removeLastCopy(
        key: Long,
        pieces: Int,
    ) {
        if (copies[key]?.size == pieces) copies.remove(key)
    }
}

/** One emulator: what is on disk and in Android's store. [restart] forgets what was only in memory. */
internal class Phone(
    val directory: File,
) {
    val store = FakeStore()
    val alerts = FakeAlerts()
    val log: LabLog = testLog(File(directory, "events.csv"))
    val flags = LabFlags(directory, log) { _: KillKind -> throw LabCrash() }
    val held = HeldFiles(File(directory, "incoming_hold"))
    val reserve = ReserveFile(File(directory, "reserve"))
    val floor = AlertFloor(File(directory, "alert_floor"))
    var now = NOW
    var roleHeld = true
    var inHand = InHand()
    var kept = KeptDeliveries()
    var copied = LastCopies()
    var secondFlags = LabFlags(File(directory, "second"), log) { _: KillKind -> throw LabCrash() }
    private var arrivals = ArrivalTimes()

    fun restart() {
        inHand = InHand()
        kept = KeptDeliveries()
        copied = LastCopies()
        arrivals = ArrivalTimes()
    }

    fun handler(alerts: LabAlerts = this.alerts) =
        IncomingHandler(store, held, reserve, alerts, flags, log, {
            now
        }, floor, inHand, arrivals) { 0L }

    /** SMS_DELIVER, as the receiver does it. */
    fun deliver(sms: IncomingSms) {
        if (handler().handle(sms) { copied.add(sms, it) } > 0) kept.add(sms)
    }

    /** The SMS_RECEIVED that follows it. */
    fun announce(sms: IncomingSms) =
        SecondChance(
            store,
            held,
            reserve,
            handler(),
            kept,
            copied,
            secondFlags,
            log,
            { now },
        ) { roleHeld }.received(sms)

    fun recovery(alerts: LabAlerts = this.alerts) =
        Recovery(store, held, reserve, alerts, flags, log, {
            now
        }, floor, inHand) { roleHeld }

    fun steps(): List<LabStep> = log.read().map { it.step }
}
