// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.AnyOf
import com.itoolverse.sabsorted.data.derived.DerivedDao
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.HitFilter
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.Likeness
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isPartUnread
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.likenessOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.search.SearchQuery
import com.itoolverse.sabsorted.data.search.parseQuery
import com.itoolverse.sabsorted.data.search.timesOf
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.textOf
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Tag
import com.itoolverse.sabsorted.parser.Warning
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException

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

private class Stored(
    val highest: HighestIds,
    val count: Int,
)

// Without a walk: the old messages were read in, the newest of each kind has a row, and there are no fewer rows
// than messages. A message with no row below the newest is missed while rows of messages that have gone make
// up the number.
private suspend fun holdsAll(
    dao: DerivedDao,
    stored: Stored,
): Boolean {
    suspend fun hasRow(
        kind: MessageKind,
        id: Long,
    ) = id == 0L || dao.rowsAt(kind, listOf(id)).isNotEmpty()

    return dao.state(SyncKey.IMPORT_FINISHED) != null &&
        hasRow(MessageKind.SMS, stored.highest.sms) &&
        hasRow(MessageKind.MMS, stored.highest.mms) &&
        dao.count() >= stored.count
}

// A part that cannot be read now does not take a message out of what is found, but all that can be read
// has to agree: nothing of a row is shown with another message.
private fun isOfRow(
    message: StoredMessage,
    row: MessageRow,
    own: OwnNumbers,
) = isPrintOf(row.exactPrint, message, own) ||
    (
        message.dateMs == row.dateMs &&
            message.box.isIncoming == row.box.isIncoming &&
            message.isPartUnread() &&
            likenessOf(row.contentPrints, message, own) == Likeness.SAME
    )

/**
 * The index says which messages; their text comes from Android's store. A hit whose message is gone, is another
 * one now, is a draft or has been binned is left out, and the page is filled further.
 */
class StoredSearchRepository(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    private val clock: PhoneClock,
    ownNumbers: suspend () -> OwnNumbers,
) : SearchRepository {
    private val ownNumbers = forReading(ownNumbers)

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What is thrown may quote a message.
    override suspend fun search(
        typed: String,
        filter: SearchFilter,
        after: SearchPosition?,
        limit: Int,
    ): SearchPage =
        try {
            pageOf(typed, filter, after, limit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unavailable: ListUnavailable) {
            throw unavailable
        } catch (failed: Exception) {
            throw ListUnavailable()
        }

    private suspend fun pageOf(
        typed: String,
        filter: SearchFilter,
        after: SearchPosition?,
        limit: Int,
    ): SearchPage {
        val query = parseQuery(typed)
        val wanted = if (query.isEmpty) 0 else limit.coerceIn(0, MAX_PAGE)
        val found = mutableListOf<ShownMessage>()
        var position = after
        // Asked once, before the index is searched, so that what arrives meanwhile is not held against it.
        val own = ownNumbers()
        // Unknown numbers can keep a message from being told from its row.
        var isComplete = !own.isUnknown && holdsAll(stored())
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
            val shown = shown(hits, own)
            if (shown.isUntold) isComplete = false
            var taken = 0
            while (taken < hits.size && found.size < wanted) {
                val row = hits[taken++]
                position = SearchPosition(row.listDateMs, row.rowId)
                shown.byRow[row.rowId]?.let(found::add)
            }
            mayBeMore = wanted > 0 && (taken < hits.size || hits.size == wanted)
        } while (mayBeMore && found.size < wanted)
        return SearchPage(found, position.takeIf { mayBeMore }, isComplete)
    }

    private suspend fun read(
        database: DerivedDatabase,
        query: SearchQuery,
        filter: SearchFilter,
        after: SearchPosition?,
        limit: Int,
    ): List<MessageRow> {
        if (limit == 0) return emptyList()
        val dao = database.search()
        val zone = clock.zone()
        val oldest = dao.oldestListDate() ?: 0
        val newest = dao.newestListDate() ?: 0
        val wanted = hitFilter(query, filter, after, zone, oldest..newest)
        return dao.hits(wanted, limit)
    }

    /** What the store holds now, or null when it does not say. */
    private suspend fun stored(): Stored? {
        val highest = store.highestIds() as? StoreAnswer.Rows
        val count = store.count() as? StoreAnswer.Rows
        return if (highest == null || count == null) null else Stored(highest.value, count.value)
    }

    // False also when derived.db is not available.
    private suspend fun holdsAll(stored: Stored?): Boolean =
        stored != null && databases.derived { holdsAll(it.dao(), stored) } == true

    /** The person's notes at these ids, none when user.db is not available. */
    private suspend fun notes(
        kind: MessageKind,
        ids: List<Long>,
    ): List<MessageDecisionRow> = databases.user { it.dao().notesAt(kind, ids) }.orEmpty()

    /** By row number, the hits that can be shown; [isUntold] when one may be there that could not be told. */
    private class Shown(
        val byRow: Map<Long, ShownMessage>,
        val isUntold: Boolean,
    ) {
        override fun toString() = "Shown(content hidden)"
    }

    private suspend fun shown(
        rows: List<MessageRow>,
        own: OwnNumbers,
    ): Shown {
        if (rows.isEmpty()) return Shown(emptyMap(), false)
        val answer = store.read(rows.map { MessageRef(it.kind, it.providerId) })
        val messages = (answer as? StoreAnswer.Rows ?: throw ListUnavailable()).value.associateBy { it.ref }
        val noted =
            rows
                .groupBy({ it.kind }, { it.providerId })
                .flatMap { (kind, ids) -> notes(kind, ids) }
                .associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }
        var isUntold = false
        val byRow =
            rows
                .mapNotNull { row ->
                    val ref = MessageRef(row.kind, row.providerId)
                    val stored = messages[ref]?.takeIf { it.box != MessageBox.DRAFT }
                    val message = stored?.takeIf { isOfRow(it, row, own) }
                    // With a part unread it may still be a message the index has nothing true of.
                    if (message == null && stored?.isPartUnread() == true) isUntold = true
                    val note =
                        noted[ref]?.takeIf {
                            message != null &&
                                (it.exactPrint == row.exactPrint || isPrintOf(it.exactPrint, message, own))
                        }
                    if (message == null || note?.binAt != null) {
                        null
                    } else {
                        // An act checks the print against what the store holds.
                        val print =
                            row.exactPrint.takeIf { isPrintOf(it, message, own) } ?: printsOf(message, own).exact
                        row.rowId to shownMessage(row, message, print, isStarred = note?.starredAt != null)
                    }
                }.toMap()
        return Shown(byRow, isUntold)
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
