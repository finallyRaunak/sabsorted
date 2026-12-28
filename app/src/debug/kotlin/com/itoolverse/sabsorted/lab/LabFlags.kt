// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.content.Context
import android.os.Process
import java.io.File
import java.io.FileOutputStream

/** A place in an experiment where the process can be made to die. */
enum class KillPoint {
    NONE,
    BEFORE_SAVE,
    DURING_REFUSAL,
    AFTER_SAVE,
    BEFORE_ALERT,
    AFTER_ALERT,
    AFTER_HANDOVER,
    AFTER_FETCH,
    AFTER_FETCH_ASKED,
    BETWEEN_PARTS,
    BEFORE_NOTICE_REMOVED,
}

enum class KillKind { PROCESS, CRASH }

/** The crash asked for by [KillKind.CRASH]. Nothing may swallow it. */
class LabCrash : IllegalStateException("lab")

private val PICTURE_POINTS =
    setOf(
        KillPoint.AFTER_FETCH,
        KillPoint.AFTER_FETCH_ASKED,
        KillPoint.BETWEEN_PARTS,
        KillPoint.BEFORE_NOTICE_REMOVED,
    )

private val lock = Any()

/** Switches kept in files, so that they hold for a process that starts later. */
class LabFlags(
    private val directory: File,
    private val log: LabLog = LabLog(File(directory, EVENTS_FILE)),
    private val killer: (KillKind) -> Unit = ::die,
) {
    private val armed = File(directory, "armed")

    var refuseStore: Boolean
        get() = isSet("refuse-store")
        set(value) = set("refuse-store", value)

    var refuseFile: Boolean
        get() = isSet("refuse-file")
        set(value) = set("refuse-file", value)

    var refuseReserve: Boolean
        get() = isSet("refuse-reserve")
        set(value) = set("refuse-reserve", value)

    /** The next [reached] of [point] dies. Arming [KillPoint.NONE] disarms. */
    fun arm(
        point: KillPoint,
        kind: KillKind,
    ) {
        synchronized(lock) { write("${point.name},${kind.name}") }
    }

    /** Dies if [point] is armed, having disarmed it first so that it dies once. */
    fun reached(point: KillPoint) {
        if (point == KillPoint.NONE) return
        val kind = take(point) ?: return
        val area = if (point in PICTURE_POINTS) LabArea.MMS else LabArea.RECEIVE
        log.add(area, LabStep.KILLED, value = point.ordinal.toLong())
        killer(kind)
    }

    private fun take(point: KillPoint): KillKind? =
        synchronized(lock) {
            val parts = if (armed.exists()) armed.readText().split(',') else emptyList()
            if (parts.firstOrNull() != point.name) return null
            write("")
            KillKind.valueOf(parts[1])
        }

    private fun write(text: String) {
        directory.mkdirs()
        FileOutputStream(armed).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
    }

    private fun isSet(name: String) = File(directory, name).exists()

    private fun set(
        name: String,
        value: Boolean,
    ) {
        directory.mkdirs()
        val file = File(directory, name)
        if (value) file.createNewFile() else file.delete()
    }
}

private fun die(kind: KillKind) {
    when (kind) {
        KillKind.PROCESS -> Process.killProcess(Process.myPid())
        KillKind.CRASH -> throw LabCrash()
    }
}

fun labFlags(context: Context): LabFlags = LabFlags(labDirectory(context))
