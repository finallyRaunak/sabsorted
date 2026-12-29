// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

private const val USUAL_LIMIT = 50

// Android 10 and 11 keep fewer.
private const val LOW_LIMIT = 25
private const val FIRST_LOW_VERSION = 29
private const val LAST_LOW_VERSION = 30

// This many places below the limit, other messages share one summary and a code makes room.
private const val NEAR_MARGIN = 10

/**
 * How many notifications of one app Android keeps on version [api], its own group header included.
 * One over that is dropped without a word. A phone may keep fewer.
 */
internal fun alertLimit(api: Int) = if (api in FIRST_LOW_VERSION..LAST_LOW_VERSION) LOW_LIMIT else USUAL_LIMIT

// The header Android adds above a group of an app's alerts. No alert of ours may use this id.
internal const val GROUP_HEADER_ID = Int.MAX_VALUE
private const val SUMMARY_ROUNDS = 5

// How often one alert that is not listed costs another alert its place, the count aside.
private const val UNLISTED_DROPS = 2

private const val SINGLE = 1
private const val SUMMARY_TAG = "SUMMARY"
private const val NANOS_PER_MILLI = 1_000_000L
private const val TICK_MILLIS = 20L

// The whole wait of one alert, how long it first waits, and how long after posting again.
private const val MOST_WAIT_MILLIS = 280L
private const val FIRST_WAIT_MILLIS = 100L
private const val NEXT_WAIT_MILLIS = 80L

/** One of the app's notifications, as Android lists it. */
class Shown(
    val tag: String,
    val id: Int,
    val channel: LabChannel?,
    val postedAt: Long,
    val number: Int,
)

/** A notification to post. [number] is what a summary counts. */
class Outgoing(
    val tag: String,
    val id: Int,
    val channel: LabChannel,
    val title: String,
    val text: String,
    val number: Int = 0,
) {
    override fun toString() = "Outgoing(id=$id, channel=$channel)"
}

interface NotificationPort {
    fun allowed(channel: LabChannel): Boolean

    fun showing(): List<Shown>

    /** Android takes it in its own time, or drops it. */
    fun notify(alert: Outgoing)

    fun cancel(
        tag: String,
        id: Int,
    )
}

interface AlertTexts {
    val summaryTitle: String

    fun summary(count: Int): String

    fun lastCopyTitle(
        piece: Int,
        of: Int,
        sender: String,
    ): String
}

/**
 * The messages the summary stands for, by their alert tags, in a file: the same message told again
 * is not counted twice, and a death between the post and the seen mark doubles nothing.
 */
class SummaryList(
    private val file: File,
) {
    /**
     * Adds [tags]; false if that could not be written. A summary once confirmed and no longer
     * [listed] was dismissed, and the count starts again.
     */
    fun add(
        tags: Collection<String>,
        listed: Boolean,
    ): Boolean {
        val (confirmed, old) = read()
        val dismissed = confirmed && !listed
        val all = (if (dismissed) emptySet() else old) + tags
        return write(confirmed && !dismissed, all)
    }

    fun size(): Int = read().second.size

    /** It has been seen listed. */
    fun confirm() {
        write(true, read().second)
    }

    private fun read(): Pair<Boolean, Set<String>> {
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        return (lines.firstOrNull() == "1") to lines.drop(1).toSet()
    }

    private fun write(
        confirmed: Boolean,
        tags: Set<String>,
    ): Boolean =
        runCatching {
            file.parentFile?.mkdirs()
            val temporary = File(file.path + ".tmp")
            FileOutputStream(temporary).use {
                it.write((listOf(if (confirmed) "1" else "0") + tags).joinToString("\n").toByteArray())
                it.fd.sync()
            }
            check(temporary.renameTo(file)) { "lab" }
        }.isSuccess
}

// The list is read, changed and posted by the delivering thread and by the confirming one.
private val summarising = Any()

/**
 * Alerts that are reported as shown only once Android lists them. With [protect] off it posts and
 * believes, so that the limit itself can be measured. [background] must run its work in order.
 */
@Suppress("ReturnCount", "TooManyFunctions", "LongParameterList")
class CheckedAlerts(
    private val port: NotificationPort,
    private val texts: AlertTexts,
    private val summaries: SummaryList,
    private val protect: Boolean = true,
    private val background: (() -> Unit) -> Unit,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val nanos: () -> Long = System::nanoTime,
    /** Posted and not yet confirmed: not listed, perhaps, but taking a place all the same. */
    private val pending: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    /** Android's limit: below it a new alert is taken, so no code gives way to the count before it. */
    private val limit: Int = USUAL_LIMIT,
    private val events: AlertEvents = AlertEvents.NONE,
) : LabAlerts {
    private val near = limit - NEAR_MARGIN
    private val onlyCounted: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val codesGivenWay: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun post(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
    ): Boolean = alert(tag, sender, text, channel, received = false)

    private fun alert(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
        received: Boolean,
    ): Boolean {
        if (!port.allowed(channel)) return false
        val alert = Outgoing(tag, SINGLE, channel, sender, text)
        if (!protect) return true.also { port.notify(alert) }
        return if (channel == LabChannel.CODES) code(alert, received) else send(alert)()
    }

    /**
     * The codes showing are the newest ones. A code just received counts as newest; one found later
     * that is older than all showing takes no code's place: a free or an ordinary one, or else the
     * summary counts it.
     */
    private fun code(
        alert: Outgoing,
        received: Boolean,
    ): Boolean {
        onlyCounted -= alert.tag
        if (received || !olderThanAll(alert)) return place(listOf(alert), received)
        if (hasPlaceBesideCodes(alert) && place(listOf(alert), received)) return true
        val counted = port.allowed(LabChannel.OTHER) && count(listOf(alert.tag)) && summarise()
        if (counted) onlyCounted += alert.tag
        return counted
    }

    override fun onlyCounted(tag: String) = tag in onlyCounted

    private fun olderThanAll(alert: Outgoing): Boolean {
        val codes = showing().filter { it.channel == LabChannel.CODES && it.tag != alert.tag }
        return codes.isNotEmpty() && codes.none { age(it) < time(alert.tag) }
    }

    // The arrival time of a message is the last part of its tag.
    private fun time(tag: String) = tag.substringAfterLast(':').toLongOrNull() ?: Long.MAX_VALUE

    private fun age(shown: Shown) = shown.tag.substringAfterLast(':').toLongOrNull() ?: shown.postedAt

    /** Whether [victim] may give way to [alert]: no code to a code that is not newer. */
    private fun mayGive(
        victim: Shown,
        alert: Outgoing,
        received: Boolean,
    ) = victim.channel != LabChannel.CODES || alert.channel != LabChannel.CODES || received ||
        age(victim) < time(alert.tag)

    /** A free place, the one kept for the summary aside, or an ordinary alert to take. */
    private fun hasPlaceBesideCodes(alert: Outgoing): Boolean {
        val all = port.showing()
        val room = if (all.any { it.tag == SUMMARY_TAG }) limit else limit - 1
        return all.size < room || all.any { it.tag == alert.tag } || oldest(emptyList(), emptySet()).any(::ordinary)
    }

    /** A code is confirmed before this returns. Anything else is confirmed in the background. */
    override fun postLater(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
        settled: (Boolean) -> Unit,
    ) {
        if (!protect) return super.postLater(tag, sender, text, channel, settled)
        if (channel == LabChannel.CODES) {
            var shown = false
            try {
                shown = alert(tag, sender, text, channel, received = true)
            } finally {
                settled(shown)
            }
            return
        }
        var handedOn = false
        try {
            if (port.allowed(channel)) {
                val confirm = send(Outgoing(tag, SINGLE, channel, sender, text))
                background {
                    var shown = false
                    try {
                        shown = survive(confirm) == true
                    } finally {
                        settled(shown)
                    }
                }
                handedOn = true
            }
        } finally {
            if (!handedOn) settled(false)
        }
    }

    override fun summary(keys: List<String>): Boolean {
        if (!port.allowed(LabChannel.OTHER)) return false
        if (!count(keys)) return false
        if (protect) return summarise()
        publish()
        return true
    }

    override fun lastCopy(
        key: Long,
        sender: String,
        pieces: List<String>,
    ): Boolean {
        if (!port.allowed(LabChannel.LAST_COPY)) return false
        val alerts =
            pieces.mapIndexed { index, piece ->
                val title = texts.lastCopyTitle(index + 1, pieces.size, sender)
                Outgoing(lastCopyTag(key), index + 1, LabChannel.LAST_COPY, title, piece)
            }
        if (!protect) return true.also { alerts.forEach(port::notify) }
        return place(alerts, received = true)
    }

    override fun removeLastCopy(
        key: Long,
        pieces: Int,
    ) {
        for (piece in 1..pieces) port.cancel(lastCopyTag(key), piece)
    }

    private fun lastCopyTag(key: Long) = "LAST:$key"

    /** Posts a message that is no code without waiting, and returns how to confirm it. */
    private fun send(alert: Outgoing): () -> Boolean {
        val taken = port.showing().mapTo(mutableSetOf()) { it.tag } + pending
        if (taken.size >= near && alert.tag !in taken) return summaryOf(alert.tag)
        pending += alert.tag
        var posted = false
        try {
            port.notify(alert)
            posted = true
        } finally {
            if (!posted) pending -= alert.tag
        }
        return {
            try {
                confirm(alert)
            } finally {
                pending -= alert.tag
            }
        }
    }

    /** Counts [tag] in the summary now and returns how to confirm it: never, if it was not written. */
    private fun summaryOf(tag: String): () -> Boolean = if (count(listOf(tag))) ::summarise else ({ false })

    private fun confirm(alert: Outgoing): Boolean {
        if (awaited(listOf(alert), after(FIRST_WAIT_MILLIS)).isEmpty()) return true
        val gaveWay = mutableListOf<String>()
        try {
            if (port.showing().size >= near) return count(listOf(alert.tag)) && summarise(gaveWay)
            port.notify(alert)
            val shown = awaited(listOf(alert), after(NEXT_WAIT_MILLIS)).isEmpty()
            // Not shown at any count: the summary says it is there, and the message stays unseen.
            if (!shown && count(listOf(alert.tag))) summarise(gaveWay)
            return shown
        } finally {
            events.late(alert.tag, gaveWay)
        }
    }

    private fun showing() = port.showing().filter { it.id != GROUP_HEADER_ID }

    private fun count(tags: List<String>) =
        synchronized(summarising) { summaries.add(tags, showing().any { it.tag == SUMMARY_TAG }) }

    /** Posts the summary unless it already says as much as the list. Returns what it should say. */
    private fun publish(): Outgoing =
        synchronized(summarising) {
            val count = summaries.size()
            val alert =
                Outgoing(SUMMARY_TAG, SINGLE, LabChannel.OTHER, texts.summaryTitle, texts.summary(count), count)
            if (missing(listOf(alert)).isNotEmpty()) port.notify(alert)
            alert
        }

    /**
     * Android sheds quick updates of one alert, so this is tried a few times. Never on the main
     * thread. [gaveWay] are the alerts this summary is to stand for, and takes the one it cancels
     * for its own place. If no summary shows at the end, those are uncovered.
     */
    private fun summarise(
        gaveWay: MutableList<String> = mutableListOf(),
        placed: List<Outgoing> = emptyList(),
    ): Boolean {
        // Switched off: no summary can show, so none is waited for.
        if (!port.allowed(LabChannel.OTHER)) return false.also { uncovered(gaveWay) }
        val gone = mutableSetOf<String>()
        var made = false
        val listedAtLast =
            (1..SUMMARY_ROUNDS).any {
                val listed = awaited(listOf(publish()), after(MOST_WAIT_MILLIS)).isEmpty()
                if (listed) {
                    synchronized(summarising) { summaries.confirm() }
                } else if (!made && port.allowed(LabChannel.OTHER) && showing().none { it.tag == SUMMARY_TAG }) {
                    // The summary gets its place, whatever the phone keeps: one is all it needs.
                    made = giveWay(summaryVictim(placed, gone, gaveWay.isNotEmpty()), gone, gaveWay)
                    if (made) count(listOf(gaveWay.last()))
                }
                listed
            }
        // A summary that shows with an older number stands for them all the same.
        if (!listedAtLast && showing().none { it.tag == SUMMARY_TAG }) uncovered(gaveWay)
        return listedAtLast
    }

    /**
     * What gave way with nothing showing for it. A code stays as it is where the person switched
     * summaries off: it was alerted once, and another try would only sound again.
     */
    private fun uncovered(gaveWay: List<String>) {
        val kept = if (port.allowed(LabChannel.OTHER)) emptySet() else codesGivenWay
        val lost = gaveWay.filter { it !in kept }
        if (lost.isNotEmpty()) events.uncovered(lost)
    }

    /**
     * The oldest ordinary alert, or else the oldest code, never the newest one. A code gives way
     * only where something that gave way before needs the summary.
     */
    private fun summaryVictim(
        placed: List<Outgoing>,
        gone: Set<String>,
        needed: Boolean,
    ): Shown? {
        // Never what the summary is posted for, which after a clock set back looks the oldest.
        val candidates = oldest(placed, gone)
        val code = candidates.dropLast(1).firstOrNull().takeIf { needed }
        return candidates.firstOrNull(::ordinary) ?: code
    }

    /** What may be cancelled for [own], oldest first. */
    private fun oldest(
        own: List<Outgoing>,
        gone: Set<String>,
    ) = showing()
        .filter { shown -> shown.key() !in gone && own.none { shown.isFor(it) } }
        .filter { it.channel != LabChannel.LAST_COPY && it.tag != SUMMARY_TAG }
        .sortedBy { age(it) }

    private fun ordinary(shown: Shown) = shown.channel != LabChannel.CODES

    private fun Shown.key() = "$id:$tag"

    private fun giveWay(
        victim: Shown?,
        gone: MutableSet<String>,
        gaveWay: MutableList<String>,
    ): Boolean {
        if (victim == null) return false
        gone += victim.key()
        gaveWay += victim.tag
        if (victim.channel == LabChannel.CODES) codesGivenWay += victim.tag
        port.cancel(victim.tag, victim.id)
        return true
    }

    private fun Shown.isFor(alert: Outgoing) = tag == alert.tag && id == alert.id

    // A summary that says more than asked for covers it.
    private fun missing(alerts: List<Outgoing>): List<Outgoing> {
        val showing = showing()
        return alerts.filter { alert -> showing.none { it.isFor(alert) && it.number >= alert.number } }
    }

    private fun after(millis: Long) = nanos() + millis * NANOS_PER_MILLI

    /** For codes and last copies: posts, making room at the limit, and waits to see them listed. */
    private fun place(
        alerts: List<Outgoing>,
        received: Boolean,
    ): Boolean {
        val end = after(MOST_WAIT_MILLIS)
        // A cancelled alert stays listed for a moment: it must not be chosen, or counted, twice.
        val gone = mutableSetOf<String>()
        val gaveWay = mutableListOf<String>()
        // An alert makes room once: a listing that is only late must not cost another on each try.
        val roomMade = mutableSetOf<Int>()
        val room = { alert: Outgoing ->
            (alert.id !in roomMade && makeRoom(alerts, gone, gaveWay, received))
                .also { if (it) roomMade += alert.id }
        }
        alerts.forEach { alert ->
            if (showing().none { it.isFor(alert) }) room(alert)
            port.notify(alert)
        }
        val drops = mutableMapOf<Int, Int>()
        var left = awaited(alerts, minOf(end, after(FIRST_WAIT_MILLIS)))
        val late = left.isNotEmpty()
        val before = gaveWay.size
        while (left.isNotEmpty() && nanos() < end) {
            left.forEach { alert ->
                if (!room(alert)) dropForUnlisted(alert, alerts, drops, gone, gaveWay, received)
                port.notify(alert)
            }
            left = awaited(left, minOf(end, after(NEXT_WAIT_MILLIS)))
        }
        if (late) events.late(alerts.first().tag, gaveWay.drop(before))
        cover(gaveWay, left, alerts)
        return left.isEmpty()
    }

    /**
     * What gave way is counted in the summary, which is posted after these and confirmed later. A
     * code that cannot show is counted too where a summary is up already, as that costs no place.
     */
    private fun cover(
        gaveWay: MutableList<String>,
        left: List<Outgoing>,
        placed: List<Outgoing>,
    ) {
        val summaryUp = showing().any { it.tag == SUMMARY_TAG }
        val unshown = left.filter { summaryUp && it.channel == LabChannel.CODES }.map { it.tag }
        val counting = gaveWay + unshown
        if (counting.isEmpty()) return
        if (count(counting)) {
            background { survive { summarise(gaveWay, placed) } }
        } else if (gaveWay.isNotEmpty()) {
            uncovered(gaveWay)
        }
    }

    /**
     * Not listed though allowed: the phone may keep fewer than the table says. An ordinary alert
     * then gives way at any count, a few times at most for each. With none, the oldest code gives
     * way to a new code, once: the newest code is the one waited for. Never a last copy.
     */
    private fun dropForUnlisted(
        alert: Outgoing,
        own: List<Outgoing>,
        drops: MutableMap<Int, Int>,
        gone: MutableSet<String>,
        gaveWay: MutableList<String>,
        received: Boolean,
    ) {
        val dropped = drops[alert.id] ?: 0
        if (dropped >= UNLISTED_DROPS || !port.allowed(alert.channel)) return
        val candidates = oldest(own, gone)
        val other = candidates.firstOrNull(::ordinary)
        val code =
            candidates.firstOrNull()?.takeIf { alert.channel == LabChannel.CODES && mayGive(it, alert, received) }
        val victim = other ?: code
        drops[alert.id] = if (other == null) UNLISTED_DROPS else dropped + 1
        giveWay(victim, gone, gaveWay)
    }

    private fun awaited(
        alerts: List<Outgoing>,
        until: Long,
    ): List<Outgoing> {
        var left = missing(alerts)
        while (left.isNotEmpty() && nanos() < until) {
            sleep(TICK_MILLIS)
            left = missing(left)
        }
        return left
    }

    /**
     * Only when as many as [near] places are taken, by alerts listed or posted and by Android's
     * header: cancels the oldest listed alert that is no code. With none left, codes give way only
     * once Android's own limit leaves no place for the new alert and the summary. Never one of
     * [own], and never a last copy. Returns whether anything was cancelled.
     */
    private fun makeRoom(
        own: List<Outgoing>,
        gone: MutableSet<String>,
        gaveWay: MutableList<String>,
        received: Boolean,
    ): Boolean {
        var cancelled = false
        while (true) {
            val all = port.showing().filter { it.key() !in gone }
            val unlisted = pending.count { tag -> tag !in gaveWay && all.none { it.tag == tag } }
            val taken = all.size + unlisted
            if (taken < near) return cancelled
            val candidates = oldest(own, gone)
            val other = candidates.firstOrNull(::ordinary)
            val room = if (all.any { it.tag == SUMMARY_TAG }) limit else limit - 1
            val victim = other ?: candidates.firstOrNull { taken >= room && mayGive(it, own.first(), received) }
            if (!giveWay(victim, gone, gaveWay)) return cancelled
            cancelled = true
            // One other alert is room enough; codes go on until the limit is clear.
            if (other != null) return true
        }
    }
}
