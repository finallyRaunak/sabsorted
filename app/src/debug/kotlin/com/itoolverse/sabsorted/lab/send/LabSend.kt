// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.labDirectory
import com.itoolverse.sabsorted.lab.labFlags
import com.itoolverse.sabsorted.lab.labLog
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/** What the send experiments share in one process. */
internal object LabSend {
    /** Marks the sends this process owns. New in every process. */
    val process: Long = Random.nextLong()

    private val holds = mutableMapOf<String, UndoHold>()
    private val recovered = AtomicBoolean()

    fun store(context: Context) = SendStore(File(labDirectory(context), "send.bin"))

    fun sender(context: Context): SmsSender {
        val app = context.applicationContext
        return SmsSender(store(app), labLog(app), AndroidSendPlatform(app), process) {
            labFlags(app).reached(KillPoint.AFTER_HANDOVER)
        }
    }

    /** The undo time of the chat with [number]. It outlives the screen, so turning it keeps counting. */
    @Synchronized
    fun hold(
        context: Context,
        number: String,
    ): UndoHold =
        holds.getOrPut(number) {
            val main = Handler(Looper.getMainLooper())
            UndoHold(number, sender(context)) { delay, run -> main.postDelayed(run, delay) }
        }

    /** The app went off screen. */
    @Synchronized
    fun leftAll() = holds.values.forEach { it.left() }

    /** Recovery runs once in each process. */
    fun recoverOnce(context: Context) {
        if (recovered.compareAndSet(false, true)) sender(context).recover()
    }
}
