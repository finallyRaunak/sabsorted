// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

/**
 * Android's notifications: at [limit] a new one is dropped without a word, and one that is taken
 * is listed [delay] nanoseconds later.
 */
internal class FakePort(
    var limit: Int = 50,
    /** Android adds a header above four alerts or more, and it counts towards the limit. */
    private val grouped: Boolean = false,
) : NotificationPort {
    private class Entry(
        val shown: Shown,
        val from: Long,
    )

    private val entries = mutableListOf<Entry>()
    var allow = true

    /** A channel the person switched off: nothing is posted to it, and its alerts are gone. */
    var blocked: LabChannel? = null
    var listingFails = false
    var postingFails = false
    var delay = 0L
    var nanos = 0L

    /** As on a device, where a cancelled alert stays listed for a moment. */
    var slowCancel = false
    val posted = mutableListOf<String>()
    val cancelled = mutableListOf<String>()
    private var time = 0L

    val shown get() = entries.map { it.shown }

    fun tags() = shown.map { it.tag }

    fun summaryCount() = shown.firstOrNull { it.tag == "SUMMARY" }?.number

    fun clear() = entries.clear()

    fun sleep(millis: Long) {
        nanos += millis * 1_000_000
    }

    override fun allowed(channel: LabChannel) = allow && channel != blocked

    override fun showing(): List<Shown> {
        check(!listingFails) { "no listing" }
        return entries.filter { it.from <= nanos }.map { it.shown }
    }

    override fun notify(alert: Outgoing) {
        check(!postingFails) { "no post" }
        posted += alert.tag
        if (alert.channel == blocked) return
        val old = entries.indexOfFirst { it.shown.tag == alert.tag && it.shown.id == alert.id }
        if (old < 0 && entries.size >= limit) return
        val from = if (old >= 0) minOf(entries[old].from, nanos + delay) else nanos + delay
        if (old >= 0) entries.removeAt(old)
        entries += Entry(Shown(alert.tag, alert.id, alert.channel, ++time, alert.number), from)
        val header = entries.any { it.shown.id == GROUP_HEADER_ID }
        if (grouped && !header && entries.size in 4 until limit) {
            entries += Entry(Shown("ranker_group", GROUP_HEADER_ID, null, ++time, 0), from)
        }
    }

    override fun cancel(
        tag: String,
        id: Int,
    ) {
        cancelled += tag
        if (!slowCancel) entries.removeAll { it.shown.tag == tag && it.shown.id == id }
    }
}

internal object Words : AlertTexts {
    override val summaryTitle = "title"

    override fun summary(count: Int) = "$count"

    override fun lastCopyTitle(
        piece: Int,
        of: Int,
        sender: String,
    ) = "$piece/$of"
}
