// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.storage

import android.content.Context
import android.os.Bundle
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.labDirectory
import java.io.File

private const val DEFAULT_SECONDS = 60
private const val DEFAULT_MAX = 100_000

private fun commitDirectory(context: Context) = File(labDirectory(context), "commit")

private fun mode(args: Bundle) = CommitMode.entries.first { it.wire == args.getString("mode") }

private fun command(
    name: String,
    run: (Context, Bundle, LabLog) -> Unit,
) = object : LabCommand {
    override val name = name

    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) = run(context, args, log)
}

/** The receiver runs these on an emulator only. */
val storageCommands: List<LabCommand> =
    listOf(
        // Returns at once. The app should be on screen, so that Android does not freeze it.
        command("commit-loop") { context, args, log ->
            val request =
                CommitRequest(
                    mode(args),
                    port = args.getInt("port"),
                    seconds = args.getInt("seconds", DEFAULT_SECONDS).toLong(),
                    maxCommits = args.getInt("max", DEFAULT_MAX).toLong(),
                )
            val started = CommitLoop.start(commitDirectory(context), request, log)
            check(started)
        },
        command("commit-stop") { _, _, _ -> CommitLoop.stop() },
        command("commit-check") { context, args, log ->
            val mode = mode(args)
            val directory = commitDirectory(context)
            val result =
                if (mode.isFile) {
                    checkFile(File(directory, NUMBER_NAME))
                } else {
                    checkDatabase(File(directory, DATABASE_NAME))
                }
            log.add(LabArea.STORAGE, LabStep.VERIFIED, id = result.highest, value = result.verdict)
        },
        command("commit-clean") { context, _, _ -> commitDirectory(context).deleteRecursively() },
    )
