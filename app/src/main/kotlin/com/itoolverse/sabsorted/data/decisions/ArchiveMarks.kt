// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser

/** The archive marks of one chat: the notes that hold them, and the latest time among them. */
internal class ArchiveMarks(
    val ids: List<Long>,
    val latestMs: Long,
    /** False when the store did not answer for every marked message. */
    val complete: Boolean,
)

/** A mark later than [nowMs] was made while the clock was wrong, and does not count as the latest. */
internal suspend fun archiveMarks(
    databases: DatabaseAccess,
    messages: SeenMessages,
    chatKey: String,
    nowMs: Long,
): ArchiveMarks {
    val ids = mutableListOf<Long>()
    var latestMs = 0L
    var complete = true
    var after = 0L
    do {
        val notes = databases.requireUser { it.dao().archivedNotes(after, PAGE) }
        val found = messages.ofChat(notes, chatKey)
        ids += found.ids
        complete = complete && found.complete
        val ofChat = found.ids.toSet()
        notes
            .filter { it.id in ofChat }
            .mapNotNull { it.archivedAt }
            .filter { it <= nowMs }
            .forEach { latestMs = maxOf(latestMs, it) }
        after = notes.lastOrNull()?.id ?: after
    } while (notes.size == PAGE)
    return ArchiveMarks(ids, latestMs, complete)
}
