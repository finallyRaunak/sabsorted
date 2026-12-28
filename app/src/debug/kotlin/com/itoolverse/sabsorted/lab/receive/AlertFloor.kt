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
     * The floor, first written as [now] if there is none or it lies later than now. If it cannot be
     * written, a day ago: that way no missed alert is skipped. Never throws.
     */
    fun ensure(now: Long): Long {
        val floor = get()
        if (floor != null && floor <= now) return floor
        return runCatching {
            set(now)
            now
        }.getOrDefault(now - DAY_MILLIS)
    }
}
