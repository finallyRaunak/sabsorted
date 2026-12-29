// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.itoolverse.sabsorted.lab.backup.backupCommands
import com.itoolverse.sabsorted.lab.data.dataCommands
import com.itoolverse.sabsorted.lab.mms.mmsCommands
import com.itoolverse.sabsorted.lab.nav.navCommands
import com.itoolverse.sabsorted.lab.receive.receiveCommands
import com.itoolverse.sabsorted.lab.send.sendCommands
import com.itoolverse.sabsorted.lab.storage.storageCommands
import kotlin.concurrent.thread

/** Something a script can ask the Lab to do. */
interface LabCommand {
    val name: String

    /** Runs off the main thread. [args] are the extras of the broadcast. */
    fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    )
}

val labCommands: List<LabCommand>
    get() =
        componentCommands + receiveCommands + sendCommands + mmsCommands + backupCommands + storageCommands +
            navCommands + dataCommands

private const val DONE = 0L
private const val UNKNOWN_COMMAND = 1L
private const val FAILED = 2L
private const val CRASH_ASKED_FOR = 3L
private const val NOT_AN_EMULATOR = 4L

/**
 * Asks [isEmulator], then runs what [find] returns, null when no such command exists, and always
 * logs how it ended, whichever of the three failed. Off an emulator nothing is looked for or run.
 */
internal fun runLabCommand(
    log: LabLog,
    isEmulator: () -> Boolean,
    find: () -> (() -> Unit)?,
) {
    runCatching {
        if (!isEmulator()) {
            NOT_AN_EMULATOR
        } else {
            find()?.let {
                it()
                DONE
            } ?: UNKNOWN_COMMAND
        }
    }.onSuccess { log.add(LabArea.PROBE, if (it == DONE) LabStep.RESULT else LabStep.ERROR, value = it) }
        .onFailure {
            // The exception's message is not logged: it could quote content.
            log.add(LabArea.PROBE, LabStep.ERROR, value = if (it is LabCrash) CRASH_ASKED_FOR else FAILED)
            if (it is LabCrash) throw it
        }
}

/** Takes commands from the shell alone: the manifest asks the sender for the DUMP permission. */
class LabCommandReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        val args = intent.extras ?: Bundle()
        val pending = goAsync()
        thread {
            try {
                val log = labLog(app)
                runLabCommand(log, { LabComponents.enableOnEmulator(app) }) {
                    labCommands.firstOrNull { it.name == args.getString("cmd") }?.let { { it.run(app, args, log) } }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
