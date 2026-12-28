// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

private const val MILLIS = 1_000L

/**
 * The undo time of one chat. Of undo, the timer and leaving the app, only the one that takes a
 * send out of [waiting] acts on it. [later] runs something after a delay in milliseconds.
 */
class UndoHold(
    private val number: String,
    private val sender: SmsSender,
    private val later: (Long, () -> Unit) -> Unit,
) {
    private val waiting = mutableListOf<Long>()

    /**
     * Sends the chat's draft. Returns false when there is none, as on a second tap, or when it
     * cannot go; the text then stays in the draft.
     */
    @Synchronized
    fun start(seconds: Int): Boolean {
        val id = sender.prepareFromBox(number, seconds * MILLIS) ?: return false
        if (seconds <= 0) {
            sender.handOver(id)
        } else {
            waiting += id
            later(seconds * MILLIS) { timeUp(id) }
        }
        return true
    }

    /** The person tapped Undo: the newest waiting send comes back. */
    @Synchronized
    fun undo() {
        waiting.removeLastOrNull()?.let { sender.undo(it) }
    }

    /** The app went off screen: every waiting send becomes a draft again, before this returns. */
    @Synchronized
    fun left() {
        // Newest first, since each returned text goes in front of what is there.
        while (waiting.isNotEmpty()) undo()
    }

    @Synchronized
    private fun timeUp(id: Long) {
        if (waiting.remove(id)) sender.timeUp(id)
    }
}
