// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One number for all that the person decided, to compare before and after.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDao
import java.security.MessageDigest

/**
 * [decisions] leaves out when something was decided (only whether), Android's ids, note numbers, change
 * numbers and the database's own row. It holds which message each note is linked to, by a mark made here of
 * that message's own sender, time and text. [everything] leaves out only `derived_lost_at`.
 */
internal class Digests(
    val decisions: String,
    val everything: String,
    val rows: Int,
)

private fun flag(at: Long?) = if (at == null) "-" else "+"

private fun line(vararg values: Any?) = values.joinToString("\u0001") { it?.toString() ?: "\u0002" }

private fun hash(lines: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    lines.sorted().forEach { digest.update((it.length.toString() + ":" + it).toByteArray()) }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Null when user.db or a linked message cannot be read. */
internal suspend fun digestsOf(
    databases: DatabaseAccess,
    store: MessageStore,
): Digests? {
    var isUnread = false
    val digests =
        databases.user { user ->
            val plain = mutableListOf<String>()
            val full = mutableListOf<String>()
            val marks: suspend (List<MessageRef>) -> Map<MessageRef, String> = { refs ->
                val answer = (store.read(refs) as? StoreAnswer.Rows)?.value
                if (answer == null) isUnread = true
                answer.orEmpty().associate { it.ref to markOf(it) }
            }
            user.dao().addNotes(plain, full, marks)
            user.dao().addRules(plain, full)
            user.dao().info()?.let { full += line("info", it.generationId, it.lastChange, it.importedAt) }
            Digests(hash(plain), hash(full), plain.size)
        }
    return digests.takeUnless { isUnread }
}

private fun markOf(message: StoredMessage) =
    hash(listOf(line(message.dateMs, message.body, message.parties.joinToString { it.address })))

private fun MessageDecisionRow.ref() = providerId?.let { MessageRef(kind, it) }

private suspend fun UserDao.addNotes(
    plain: MutableList<String>,
    full: MutableList<String>,
    marks: suspend (List<MessageRef>) -> Map<MessageRef, String>,
) = everyNote { page ->
    val read = marks(page.mapNotNull { it.ref() })
    page.forEach { n ->
        val of = n.ref()?.let { read[it] ?: "gone" } ?: "unlinked"
        plain +=
            line(
                "note",
                of,
                n.kind,
                n.fingerprint,
                n.exactPrint,
                n.recipe,
                n.dateMs,
                flag(n.starredAt),
                flag(n.archivedAt),
                flag(n.binAt),
                n.identicalCount,
                n.correctedCategory,
                n.country,
                flag(n.notSpamAt),
                flag(n.markedSpamAt),
                flag(n.decidedAt),
                flag(n.keptAt),
            )
        full +=
            line(
                "note",
                n.id,
                n.kind,
                n.providerId,
                n.fingerprint,
                n.exactPrint,
                n.recipe,
                n.dateMs,
                n.starredAt,
                n.archivedAt,
                n.binAt,
                n.identicalCount,
                n.correctedCategory,
                n.country,
                n.notSpamAt,
                n.markedSpamAt,
                n.decidedAt,
                n.keptAt,
                n.unmatchedSince,
                n.changeSeq,
            )
    }
}

private suspend fun UserDao.addRules(
    plain: MutableList<String>,
    full: MutableList<String>,
) {
    allChatDecisions().forEach {
        plain += line("chat", it.chatKey, flag(it.pinnedAt), flag(it.mutedAt))
        full += line("chat", it.chatKey, it.pinnedAt, it.mutedAt, it.changeSeq)
    }
    senderRules().forEach {
        plain += line("list", it.senderKey, it.list, flag(it.removedAt))
        full += line("list", it.senderKey, it.list, it.createdAt, it.removedAt, it.changeSeq)
    }
    corrections().forEach {
        plain += line("correction", it.senderKey, it.category, flag(it.removedAt))
        full += line("correction", it.senderKey, it.category, it.createdAt, it.removedAt, it.changeSeq)
    }
    spamRules().forEach {
        plain += line("rule", it.ruleType, it.value, flag(it.removedAt))
        full += line("rule", it.id, it.ruleType, it.value, it.createdAt, it.removedAt, it.changeSeq)
    }
}
