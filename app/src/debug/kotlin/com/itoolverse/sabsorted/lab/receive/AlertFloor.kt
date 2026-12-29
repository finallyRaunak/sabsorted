// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import java.io.File
import java.io.FileOutputStream

/** The time from which a missed alert counts, in a small file replaced whole. */
class AlertFloor(
    private val file: File,
) {
    fun get(): Long? = runCatching { file.readText().toLong() }.getOrNull()

    fun set(time: Long) {
        file.parentFile?.mkdirs()
        val temporary = File(file.path + ".tmp")
        FileOutputStream(temporary).use {
            it.write(time.toString().toByteArray())
            it.fd.sync()
        }
        check(temporary.renameTo(file)) { "lab" }
    }

    /**
     * The floor. A missing one is first written as the start of the 24-hour window, never as [now]:
     * that could silence a message saved and not alerted. One later than [now] is brought back to
     * it. If it cannot be written, a day ago: that way no missed alert is skipped. Never throws.
     */
    fun ensure(now: Long): Long {
        val floor = get()
        if (floor != null && floor <= now) return floor
        val written = if (floor == null) now - DAY_MILLIS else now
        return runCatching {
            set(written)
            written
        }.getOrDefault(now - DAY_MILLIS)
    }
}

/**
 * The app became the SMS app. Only a first time, with no floor and nothing saved, sets the floor to
 * [now]; a role regained leaves it. If that cannot be told, none is set.
 */
internal fun roleGained(
    floor: AlertFloor,
    store: SmsStore,
    held: HeldFiles,
    reserve: ReserveFile,
    now: Long,
) {
    val first =
        floor.get() == null &&
            held.complete().isEmpty() &&
            reserve.complete().isEmpty() &&
            survive { store.savedByUs() } == false
    if (first) floor.set(now)
}
