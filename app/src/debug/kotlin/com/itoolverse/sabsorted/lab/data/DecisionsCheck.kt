// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The decisions of user.db, counted by kind, and every linked note held against the row it names.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDao

private const val PAGE = 500

/** Every note of user.db, a page at a time. */
internal suspend fun UserDao.everyNote(each: suspend (List<MessageDecisionRow>) -> Unit) {
    MessageKind.entries.forEach { kind ->
        var after = Long.MIN_VALUE
        do {
            val page = linkedNotes(kind, after, PAGE)
            if (page.isNotEmpty()) each(page)
            after = page.lastOrNull()?.providerId ?: after
        } while (page.size == PAGE)
    }
    var after = 0L
    do {
        val page = unmatchedNotes(after, PAGE)
        if (page.isNotEmpty()) each(page)
        after = page.lastOrNull()?.id ?: after
    } while (page.size == PAGE)
}

internal class DecisionsCheck(
    private val databases: DatabaseAccess,
    private val numbers: MutableMap<String, Long>,
) {
    private fun add(
        name: String,
        count: Int,
    ) {
        numbers[name] = (numbers[name] ?: 0) + count
    }

    suspend fun run() {
        val notes = mutableListOf<List<MessageDecisionRow>>()
        val isRead =
            databases.user { user ->
                val dao = user.dao()
                dao.everyNote { notes += it }
                val lists = dao.senderRules().filter { it.removedAt == null }
                add("lists", lists.size)
                lists.groupBy { it.list }.forEach { add("list" + it.key.name, it.value.size) }
                add("senderCorrections", dao.corrections().count { it.removedAt == null })
                val rules = dao.spamRules().filter { it.removedAt == null }
                add("senderSpamRules", rules.count { it.ruleType == SpamRuleType.SENDER })
                add("wordRules", rules.count { it.ruleType == SpamRuleType.WORDS })
                val chats = dao.allChatDecisions()
                add("pins", chats.count { it.pinnedAt != null })
                add("mutedChats", chats.count { it.mutedAt != null })
                true
            }
        if (isRead != true) {
            add("unread", 1)
            return
        }
        notes.forEach { page -> count(page) }
    }

    private suspend fun count(page: List<MessageDecisionRow>) {
        add("notesLinked", page.count { it.providerId != null })
        add("notesWaiting", page.count { it.providerId == null })
        add("notesStarred", page.count { it.starredAt != null })
        add("notesArchived", page.count { it.archivedAt != null })
        add("notesBinned", page.count { it.binAt != null })
        add("notesCorrected", page.count { it.correctedCategory != null })
        add("notesMarkedSpam", page.count { it.markedSpamAt != null })
        add("notesNotSpam", page.count { it.notSpamAt != null })
        page.filter { it.providerId != null }.groupBy { it.kind }.forEach { (kind, ofKind) ->
            val rows = databases.derived { it.dao().rowsAt(kind, ofKind.map { note -> checkNotNull(note.providerId) }) }
            if (rows == null) {
                add("unread", 1)
            } else {
                val prints = rows.associate { it.providerId to it.exactPrint }
                add("notesNotOfTheirRow", ofKind.count { prints[it.providerId] != it.exactPrint })
            }
        }
    }
}
