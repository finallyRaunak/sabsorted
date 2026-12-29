// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Brings the data up to date while the app is open. It is not called when a message starts the process, so
 * that nothing runs beside the message. Nothing that fails here ends the app or the watching.
 */
class KeepingUp(
    /** Lives as long as the process: work that was begun goes on when the app is closed. */
    private val app: CoroutineScope,
    /** All there is to do, as nothing is known of the time since the app was last open. */
    private val opened: suspend () -> Unit,
    private val changed: suspend () -> Unit,
    /** Asked for at each opening: what was watched before a permission came may never have spoken. */
    private val changes: () -> Flow<Unit>,
    /** Speaks when the index is found empty, also when it was lost while the app is open. */
    private val lost: Flow<Unit>,
) {
    /** Runs until cancelled, which stops the watching alone. What comes during a run is taken in as one. */
    suspend fun whileOpen() {
        coroutineScope {
            val due = Channel<Unit>(Channel.CONFLATED)
            val isStartDue = AtomicBoolean(true)
            due.trySend(Unit)
            launch { safely { changes().collect { due.trySend(Unit) } } }
            launch {
                safely {
                    lost.collect {
                        isStartDue.set(true)
                        due.trySend(Unit)
                    }
                }
            }
            due.consumeEach {
                val work = if (isStartDue.getAndSet(false)) opened else changed
                app.launch { safely(work) }.join()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private suspend fun safely(work: suspend () -> Unit) {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            // Done again at the next opening.
        }
    }
}
