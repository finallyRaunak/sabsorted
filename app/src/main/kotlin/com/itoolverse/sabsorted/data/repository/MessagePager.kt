// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub

private const val MAX_LIMIT = 500

/** Newest first, and at one time in the order the store pages in. */
internal val LIST_ORDER: Comparator<ListEntry> =
    compareByDescending<ListEntry> { it.listDateMs }
        .thenByDescending { it.ref.id }
        .thenBy { it.ref.kind == MessageKind.MMS }

/**
 * The messages of one list, one at a time, newest first. [source] is gone down only as far as the list is read,
 * and every message it gives is laid under the index and the decisions of then. The index is asked besides for
 * rows listed later than the store dates them, which would be reached too late. Only ids of the messages given
 * are held, so that none is given twice.
 *
 * A message with no row whose sending time lists it higher than its place in the store comes when its date is
 * reached: out of order, never left out.
 */
internal class ListWalk(
    private val overlay: StoreOverlay,
    private val databases: DatabaseAccess,
    private val source: StubSource,
    private val reading: ListReading,
) {
    private var isSourceRead = false

    /** The date of the last message looked at. Every one not yet looked at is dated at or before it. */
    private var walkedTo = Long.MAX_VALUE
    private var found = ArrayDeque<ListEntry>()

    // The rows listed late, a page at a time, down to [walkedTo]. All are listed above the next one to read.
    private var late = ArrayDeque<ListEntry>()
    private var lateBelow = Long.MAX_VALUE
    private var lateRow = Long.MAX_VALUE
    private var hasLate = false

    private val given = HashSet<MessageRef>()
    private var batches = 0

    /** Batches of the source read so far. */
    val pages: Int get() = batches

    /** The next message, or null at the end, and also when more would have to be read and [mayRead] says no. */
    suspend fun next(mayRead: () -> Boolean): ListEntry? {
        while (true) {
            if (late.isEmpty() && hasLate) {
                readLate()
                continue
            }
            val entry = takeNewest()
            if (entry != null) {
                if (given.add(entry.ref)) return entry
            } else if (isSourceRead || !mayRead()) {
                return null
            } else {
                readBatch()
            }
        }
    }

    private fun takeNewest(): ListEntry? {
        val walked = found.firstOrNull()
        val listedLate = late.firstOrNull()
        val isLateNewer = listedLate != null && (walked == null || LIST_ORDER.compare(listedLate, walked) < 0)
        return if (isLateNewer) late.removeFirst() else found.removeFirstOrNull()
    }

    // Nothing is kept of a batch until all of it was read, so that a failed call can be made again.
    private suspend fun readBatch() {
        val batch = source.next()
        val entries = overlay.entries(batch.stubs)
        found = ArrayDeque(entries.sortedWith(LIST_ORDER))
        batch.taken()
        walkedTo = batch.stubs.lastOrNull()?.dateMs ?: walkedTo
        isSourceRead = batch.isLast
        // Once every message was looked at, there is nothing that would be reached too late.
        hasLate = !isSourceRead
        batches++
    }

    // Rows listed at [walkedTo] or after whose message is dated too early to have been looked at.
    private suspend fun readLate() {
        val rows =
            readable {
                databases.derived { it.lists().listedLate(walkedTo, lateBelow, lateRow, reading.pageSize) }
            }.orEmpty()
        val stubs =
            rows.filter { it.dateMs <= walkedTo }.map {
                val ref = MessageRef(it.kind, it.providerId)
                MessageStub(ref, it.dateMs, it.box, it.isRead, it.threadId)
            }
        // One whose row turns out to be of another message is met at its own place.
        val entries = overlay.entries(stubs, readAll = true).filter { it.listDateMs >= walkedTo }
        late = ArrayDeque(entries.sortedWith(LIST_ORDER))
        hasLate = rows.size == reading.pageSize
        lateBelow = if (hasLate) rows.last().listDateMs else walkedTo
        lateRow = if (hasLate) rows.last().rowId else Long.MIN_VALUE
    }
}

/**
 * One page at a time from [walk]. [take] says which message an entry shows, if any, and [finish] makes the
 * page of them. A page is given short rather than reading far for the rest. What was taken is held until it
 * was given, so that a call that is cancelled or throws loses nothing.
 */
@Suppress("LongParameterList") // One for each step of a page.
internal class ListPager<T>(
    private val walk: ListWalk,
    private val overlay: StoreOverlay,
    private val spec: ListSpec,
    private val reading: ListReading,
    private val take: (ListEntry) -> ShownMessage?,
    private val finish: suspend (List<ShownMessage>) -> List<T>,
) : Pager<T> {
    private val held = ArrayList<ShownMessage>()
    private var hasGiven = false
    private var isLost = false

    override suspend fun next(limit: Int): List<T> {
        if (isLost) throw ListUnavailable()
        val size = limit.coerceIn(0, MAX_LIMIT)
        try {
            fill(size)
        } catch (unavailable: ListUnavailable) {
            // What was found is given now; the next call reads again and says so.
            if (held.isEmpty()) throw unavailable
        }
        val page = held.take(size)
        val finished = finish(page)
        held.subList(0, page.size).clear()
        hasGiven = hasGiven || page.isNotEmpty()
        return finished
    }

    private suspend fun fill(size: Int) {
        if (held.size >= size) return
        overlay.begin()
        val before = walk.pages
        while (held.size < size) {
            val entry = walk.next { held.isEmpty() || walk.pages - before < reading.pagesPerCall } ?: break
            take(entry)?.let(held::add)
        }
        // Nothing hidden was found and only the rows were asked: that there is nothing cannot be said.
        val foundNothing = held.isEmpty() && !hasGiven && size > 0
        if (foundNothing && spec.isHiddenPlace && overlay.isBlind) {
            isLost = true
            throw ListUnavailable()
        }
    }
}
