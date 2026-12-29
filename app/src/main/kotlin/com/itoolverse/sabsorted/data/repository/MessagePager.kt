// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition

private const val MAX_LIMIT = 500

/** Newest first, and at one time in the order the store pages in. */
internal val LIST_ORDER: Comparator<ShownMessage> =
    compareByDescending<ShownMessage> { it.listDateMs }
        .thenByDescending { it.handle.ref.id }
        .thenBy { it.handle.ref.kind == MessageKind.MMS }

/**
 * The messages of one list, one at a time, newest first. The store is walked from its newest message down, a
 * page at a time and only as far as the list is read, so that every message is met whatever the index holds.
 * The index is asked besides for rows listed later than the store dates them, which the walk would reach too
 * late. Only ids of the messages given are held, so that none is given twice.
 *
 * A message with no row whose sending time lists it higher than its place in the store comes when the walk
 * reaches it: out of order, never left out.
 */
internal class ListWalk(
    private val overlay: StoreOverlay,
    private val databases: ListDatabases,
    private val store: MessageStore,
    private val spec: ListSpec,
    private val reading: ListReading,
) {
    private var position = StorePosition()
    private var isStoreRead = false

    /** The date of the last message walked over. Every message not yet walked over is dated at or before it. */
    private var walkedTo = Long.MAX_VALUE
    private var found = ArrayDeque<ShownMessage>()

    // The rows listed late, a page at a time, down to [walkedTo]. All are listed above the next one to read.
    private var late = ArrayDeque<ShownMessage>()
    private var lateBelow = Long.MAX_VALUE
    private var lateRow = Long.MAX_VALUE
    private var hasLate = false

    private val given = HashSet<MessageRef>()
    private var pagesRead = 0

    /** Pages of the store read so far. */
    val pages: Int get() = pagesRead

    /** The next message, or null at the end, and also when more would have to be read and [mayRead] is false. */
    suspend fun next(mayRead: Boolean): ShownMessage? {
        while (true) {
            if (late.isEmpty() && hasLate) {
                readLate()
                continue
            }
            val message = takeNewest()
            if (message != null) {
                if (given.add(message.handle.ref)) return message
            } else if (isStoreRead || !mayRead) {
                return null
            } else {
                readPage()
            }
        }
    }

    private fun takeNewest(): ShownMessage? {
        val walked = found.firstOrNull()
        val listedLate = late.firstOrNull()
        val isLateNewer = listedLate != null && (walked == null || LIST_ORDER.compare(listedLate, walked) < 0)
        return if (isLateNewer) late.removeFirst() else found.removeFirstOrNull()
    }

    // Nothing is kept of a page until all of it was read, so that a failed call can be made again.
    private suspend fun readPage() {
        val page = store.newestStubs(position, reading.pageSize) as? StoreAnswer.Rows ?: throw ListUnavailable()
        val stubs = page.value.stubs
        val messages = overlay.messages(stubs.associate { it.ref to it.dateMs }, spec)
        found = ArrayDeque(messages.sortedWith(LIST_ORDER))
        position = page.value.next
        walkedTo = stubs.lastOrNull()?.dateMs ?: walkedTo
        isStoreRead = page.value.isLast || stubs.isEmpty()
        // Once the whole store was walked over, there is nothing the walk would reach too late.
        hasLate = !isStoreRead
        pagesRead++
    }

    // Rows listed at [walkedTo] or after whose message is dated too early to have been walked over.
    private suspend fun readLate() {
        val rows =
            readable {
                databases.derived { it.lists().listedLate(walkedTo, lateBelow, lateRow, reading.pageSize) }
            }.orEmpty()
        val unwalked = rows.filter { it.dateMs <= walkedTo }
        val dates = unwalked.associate { MessageRef(it.kind, it.providerId) to it.dateMs }
        // One whose row turns out to be of another message is met by the walk, at its own place.
        val messages = if (dates.isEmpty()) emptyList() else overlay.messages(dates, spec)
        late = ArrayDeque(messages.filter { it.listDateMs >= walkedTo }.sortedWith(LIST_ORDER))
        hasLate = rows.size == reading.pageSize
        lateBelow = if (hasLate) rows.last().listDateMs else walkedTo
        lateRow = if (hasLate) rows.last().rowId else Long.MIN_VALUE
    }
}

/** One chat's messages, or the starred ones. A page is given short rather than reading far for the rest. */
internal class MessagePager(
    private val walk: ListWalk,
    private val reading: ListReading,
) : Pager<ShownMessage> {
    override suspend fun next(limit: Int): List<ShownMessage> = page(walk, reading, limit) { it }
}

/** Fills a page from [walk] with what [take] makes of each message; null leaves it out. */
internal suspend fun <T> page(
    walk: ListWalk,
    reading: ListReading,
    limit: Int,
    take: (ShownMessage) -> T?,
): List<T> {
    val found = mutableListOf<T>()
    val before = walk.pages
    try {
        while (found.size < limit.coerceAtMost(MAX_LIMIT)) {
            val message = walk.next(mayRead = found.isEmpty() || walk.pages - before < reading.pagesPerCall) ?: break
            take(message)?.let(found::add)
        }
    } catch (unavailable: ListUnavailable) {
        // What was found is given now; the next call reads again and says so.
        if (found.isEmpty()) throw unavailable
    }
    return found
}
