// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Brings the data up to date while the app is open. It is not called when a message starts the process, so
 * that nothing runs beside the message. One in a process.
 */
class KeepingUp(
    /** Lives as long as the process: work that was begun goes on when the app is closed. */
    private val app: CoroutineScope,
    /** Whether all was done; if not, the next opening starts anew. */
    private val start: suspend () -> Boolean,
    private val opened: suspend () -> Unit,
    private val changed: suspend () -> Unit,
    /** Asked for at each opening: what was watched before a permission came may never have spoken. */
    private val changes: () -> Flow<Unit>,
) {
    private val isStarted = AtomicBoolean()

    /** Runs until cancelled, which stops the watching alone. Changes that come meanwhile are taken in as one. */
    suspend fun whileOpen() {
        coroutineScope {
            val due = Channel<Unit>(Channel.CONFLATED)
            launch { changes().collect { due.trySend(Unit) } }
            app.launch { if (isStarted.get()) opened() else isStarted.set(start()) }.join()
            due.consumeEach { app.launch { changed() }.join() }
        }
    }
}
