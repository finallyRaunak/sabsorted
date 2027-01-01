// `bkp-decide`, `bkp-decisions` and `bkp-empty`: stars, archive and bin set and listed, and the bin's emptying.

package com.itoolverse.sabsorted.lab.backupflow

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.lab.data.everyRow

private const val DAY_MS = 86_400_000L
private const val WEEK = 7
private const val PAGE = 400

private fun named(
    kind: MessageKind,
    id: Long,
) = (if (kind == MessageKind.SMS) "s" else "m") + id

private fun Call.wanted(
    rows: List<MessageRow>,
    key: String,
): List<MessageRow> {
    val ids = args.getString(key)?.split(",")?.toSet() ?: return emptyList()
    return rows.filter { named(it.kind, it.providerId) in ids }
}

private fun MessageRow.handle() = MessageHandle(MessageRef(kind, providerId), exactPrint)

/**
 * `star`, `archive` (their chats) and `bin`, each ids such as `s12,m5`. `limit` is 7 or 30 days to confirm, and
 * `age` puts the binned ones that many days back.
 */
internal suspend fun Call.decide(): Map<String, Any?> {
    data.sync().onAppOpened()
    val rows = everyRow(data)
    val decisions = data.decisions()
    val star = wanted(rows, "star")
    val archive = wanted(rows, "archive").map { it.chatKey }.toSet()
    val bin = wanted(rows, "bin")
    val outcomes =
        star.map { decisions.setStarred(it.handle(), true).outcome } +
            archive.map { decisions.setArchived(it, true).outcome } +
            listOfNotNull(bin.takeIf { it.isNotEmpty() }?.let { decisions.moveToBin(it.map { row -> row.handle() }) })
                .map { it.outcome }
    val limit = args.getInt("limit")
    if (limit > 0) check(entry.removal().confirmLimit(if (limit == WEEK) BinLimit.DAYS_7 else BinLimit.DAYS_30))
    if (args.getInt("age") > 0) age(bin, args.getInt("age"))
    return mapOf("done" to outcomes.count { it.name == "DONE" }, "of" to outcomes.size)
}

private suspend fun Call.age(
    rows: List<MessageRow>,
    days: Int,
) {
    val then = System.currentTimeMillis() - days * DAY_MS
    checkNotNull(
        entry.databases().user { user ->
            rows.groupBy { it.kind }.forEach { (kind, ofKind) ->
                user.dao().notesAt(kind, ofKind.map { it.providerId }).forEach { note ->
                    if (note.binAt != null) user.dao().updateNote(note.copy(binAt = then))
                }
            }
        },
    )
}

/** Every message the person decided something of, by id, with what. */
internal suspend fun Call.decisions(): Map<String, Any?> {
    data.sync().onAppOpened()
    val byKind = everyRow(data).groupBy { it.kind }
    val notes =
        checkNotNull(
            entry.databases().user { user ->
                byKind.flatMap { (kind, rows) ->
                    rows.map { it.providerId }.chunked(PAGE).flatMap { user.dao().notesAt(kind, it) }
                }
            },
        )
    return mapOf(
        "notes" to
            notes.mapNotNull { note ->
                val id = note.providerId ?: return@mapNotNull null
                val flags =
                    listOfNotNull(
                        note.starredAt?.let { "star" },
                        note.archivedAt?.let { "archived" },
                        note.binAt?.let { "bin" },
                    )
                if (flags.isEmpty()) null else named(note.kind, id) + ":" + flags.joinToString("+")
            },
    )
}

/** What the weekly job and a start do with the bin. */
internal suspend fun Call.emptyBin(): Map<String, Any?> {
    val removal = entry.removal()
    removal.emptyDue()
    return mapOf("waits" to (removal.waitsBecause()?.name ?: "NONE"))
}
