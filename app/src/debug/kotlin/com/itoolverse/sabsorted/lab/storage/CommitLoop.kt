// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.storage

import android.os.SystemClock
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/** The computer that runs the emulator, as the emulator sees it. */
private const val COMPUTER = "10.0.2.2"
private const val CONNECT_MILLIS = 5_000
private const val MILLIS = 1_000L

/** What the loop writes to. [commit] returns only when the number is committed. */
internal interface CommitTarget : AutoCloseable {
    fun commit(number: Long)
}

/**
 * Commits 1, 2, 3 and so on. A number is acknowledged only after its commit returned, so whatever
 * the other side has read was committed. Returns the last number.
 */
internal fun commitNumbers(
    target: CommitTarget,
    acknowledge: (Long) -> Unit,
    maxCommits: Long,
    goOn: () -> Boolean,
): Long {
    var number = 0L
    while (number < maxCommits && goOn()) {
        target.commit(number + 1)
        number++
        acknowledge(number)
    }
    return number
}

/** What a loop was asked to do. */
internal data class CommitRequest(
    val mode: CommitMode,
    val port: Int,
    val seconds: Long,
    val maxCommits: Long,
)

/**
 * The loop that a power cut is meant to interrupt: one at a time, on its own thread, sending each
 * number to the computer over one connection. Nothing else is written while it runs, because a
 * flush of another file could flush the loop's data too.
 */
internal object CommitLoop {
    private class Run {
        @Volatile var stopped = false
        val socket = Socket()
    }

    private var current: Run? = null

    /** False when a loop is running already. */
    fun start(
        directory: File,
        request: CommitRequest,
        log: LabLog,
    ): Boolean {
        val mode = request.mode
        val run = synchronized(this) { if (current == null) Run().also { current = it } else null } ?: return false
        thread {
            var last = 0L
            runCatching {
                run.socket.use { socket ->
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(COMPUTER, request.port), CONNECT_MILLIS)
                    val out = socket.getOutputStream()
                    openTarget(directory, mode).use { target ->
                        // Before the first commit: the settings the database reported.
                        log.add(LabArea.STORAGE, LabStep.OPENED, id = mode.ordinal.toLong(), value = target.opened)
                        val deadline = SystemClock.elapsedRealtime() + request.seconds * MILLIS
                        commitNumbers(
                            target,
                            {
                                last = it
                                out.write("$it\n".toByteArray())
                            },
                            request.maxCommits,
                        ) { !run.stopped && SystemClock.elapsedRealtime() < deadline }
                    }
                }
            }.onFailure {
                if (!run.stopped) log.add(LabArea.STORAGE, LabStep.ERROR, value = sqliteVerdict(it))
            }
            log.add(LabArea.STORAGE, LabStep.COMMITTED, id = last, value = mode.ordinal.toLong())
            synchronized(this) { current = null }
        }
        return true
    }

    /** Also ends a loop that waits for the computer to read. */
    fun stop() {
        synchronized(this) { current }?.let {
            it.stopped = true
            it.socket.close()
        }
    }
}
