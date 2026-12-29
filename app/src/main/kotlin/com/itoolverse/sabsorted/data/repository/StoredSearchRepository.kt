// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.AnyOf
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.HitFilter
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.mayBeUnread
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.search.SearchQuery
import com.itoolverse.sabsorted.data.search.parseQuery
import com.itoolverse.sabsorted.data.search.timesOf
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.textOf
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Tag
import com.itoolverse.sabsorted.parser.Warning
import java.time.ZoneId

private const val MAX_PAGE = 500

/** What [query] and [filter] ask of the index, where [listDates] are those of the oldest and newest row. */
internal fun hitFilter(
    query: SearchQuery,
    filter: SearchFilter,
    after: SearchPosition?,
    zone: ZoneId,
    listDates: LongRange,
) = HitFilter(
    match = query.match,
    anyOf =
        query.anyOf.map { AnyOf(emptyList(), it) } +
            query.months.map { AnyOf(it.ranges(zone, listDates.first, listDates.last), it.matches) },
    category = filter.category,
    within = filter.month?.let { timesOf(it, zone) },
    afterDateMs = after?.listDateMs ?: Long.MAX_VALUE,
    afterRow = after?.rowId ?: Long.MAX_VALUE,
)

/** Rows the index found, and whether it holds every message there was to read in. */
class IndexHits(
    val rows: List<MessageRow>,
    val indexComplete: Boolean,
)

/**
 * The index says which messages; their text comes from Android's store. A hit whose message is gone, is another
 * one now or has been binned is left out, and the page is filled further.
 */
class StoredSearchRepository(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    private val clock: PhoneClock,
    private val ownNumbers: suspend () -> OwnNumbers,
) : SearchRepository {
    override suspend fun search(
        typed: String,
        filter: SearchFilter,
        after: SearchPosition?,
        limit: Int,
    ): SearchPage {
        val query = parseQuery(typed)
        val wanted = if (query.isEmpty) 0 else limit.coerceIn(0, MAX_PAGE)
        val found = mutableListOf<ShownMessage>()
        var position = after
        var isComplete = true
        var mayBeMore: Boolean
        do {
            val hits = databases.derived { read(it, query, filter, position, wanted) }
            if (hits == null) {
                // What was not looked at is never passed off as not there.
                isComplete = false
                // The place is kept, so that the caller can go on from it.
                mayBeMore = true
                break
            }
            isComplete = isComplete && hits.indexComplete
            val shown = shown(hits.rows)
            var taken = 0
            while (taken < hits.rows.size && found.size < wanted) {
                val row = hits.rows[taken++]
                position = SearchPosition(row.listDateMs, row.rowId)
                shown[row.rowId]?.let(found::add)
            }
            mayBeMore = wanted > 0 && (taken < hits.rows.size || hits.rows.size == wanted)
        } while (mayBeMore && found.size < wanted)
        return SearchPage(found, position.takeIf { mayBeMore }, isComplete)
    }

    private suspend fun read(
        database: DerivedDatabase,
        query: SearchQuery,
        filter: SearchFilter,
        after: SearchPosition?,
        limit: Int,
    ): IndexHits {
        val isComplete = database.dao().state(SyncKey.IMPORT_FINISHED) != null
        if (limit == 0) return IndexHits(emptyList(), isComplete)
        val dao = database.search()
        val zone = clock.zone()
        val oldest = dao.oldestListDate() ?: 0
        val newest = dao.newestListDate() ?: 0
        val wanted = hitFilter(query, filter, after, zone, oldest..newest)
        return IndexHits(dao.hits(wanted, limit), isComplete)
    }

    /** The person's notes at these ids, none when user.db is not available. */
    private suspend fun notes(
        kind: MessageKind,
        ids: List<Long>,
    ): List<MessageDecisionRow> = databases.user { it.dao().notesAt(kind, ids) }.orEmpty()

    /** By row number, those of [rows] that can be shown. */
    private suspend fun shown(rows: List<MessageRow>): Map<Long, ShownMessage> {
        if (rows.isEmpty()) return emptyMap()
        val answer = store.read(rows.map { MessageRef(it.kind, it.providerId) })
        val messages = (answer as? StoreAnswer.Rows ?: throw ListUnavailable()).value.associateBy { it.ref }
        val own = ownNumbers()
        val noted =
            rows
                .groupBy({ it.kind }, { it.providerId })
                .flatMap { (kind, ids) -> notes(kind, ids) }
                .associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }
        return rows
            .mapNotNull { row ->
                val ref = MessageRef(row.kind, row.providerId)
                // A part that cannot be read now does not take a message out of what is found.
                val message =
                    messages[ref]?.takeIf { isPrintOf(row.exactPrint, it, own) || it.mayBeUnread(row.dateMs) }
                val note = noted[ref]?.takeIf { message != null && isPrintOf(it.exactPrint, message, own) }
                if (message == null || note?.binAt != null) {
                    null
                } else {
                    // An act checks the print against what the store holds.
                    val print =
                        row.exactPrint.takeIf { isPrintOf(it, message, own) } ?: printsOf(message, own).exact
                    row.rowId to shownMessage(row, message, print, isStarred = note?.starredAt != null)
                }
            }.toMap()
    }

    private fun shownMessage(
        row: MessageRow,
        message: StoredMessage,
        exactPrint: String,
        isStarred: Boolean,
    ) = ShownMessage(
        handle = MessageHandle(message.ref, exactPrint),
        chatKey = row.chatKey,
        sender = message.sender,
        body = textOf(message),
        listDateMs = row.listDateMs,
        box = message.box,
        isRead = message.isRead,
        place = row.placement,
        category = row.category,
        reason = row.reason,
        tags = names(row.tags).mapNotNull { name -> Tag.entries.firstOrNull { it.name == name } },
        warnings = warningsIn(row.warnings),
        isStarred = isStarred,
    )

    private fun warningsIn(text: String): Set<Warning> =
        names(text).mapNotNullTo(mutableSetOf()) { name -> Warning.entries.firstOrNull { it.name == name } }

    // Each name in a row has a comma after it.
    private fun names(text: String) = text.split(',')
}
