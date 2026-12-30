// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.store.StoreAnswer

private const val MAX_LIMIT = 500

/** Newest first, and at one time in the order the store pages in. */
internal val LIST_ORDER: Comparator<ListEntry> =
    compareByDescending<ListEntry> { it.listDateMs }
        .thenByDescending { it.ref.id }
        .thenBy { it.ref.kind == MessageKind.MMS }

/** A message whose sending time, not the time the store dates it, is what lists show. */
private class SentLater(
    val stub: MessageStub,
    val listDateMs: Long,
)

/**
 * The messages sent long after the time the store dates them, which a walk down the store would reach too late.
 * They are asked for once, when the walk has more to read; they are given in the order of their lists. When the
 * store does not tell them, those that have a row are taken from the index, so that a chat of such a message is
 * not met in the wrong order.
 */
internal class SentLaterQueue(
    private val sources: ListSources,
) {
    private var waiting: ArrayDeque<SentLater>? = null

    /**
     * Up to [limit] listed at [walkedTo] or after and not looked at yet, newest listed first, with whether more
     * follow. They stay until [taken]. None when neither says, and they are asked again the next time: such a
     * message then comes late in the list, never left out.
     */
    suspend fun next(
        walkedTo: Long,
        limit: Int,
    ): Pair<List<MessageStub>, Boolean> {
        val all = waiting ?: ask()?.also { waiting = it } ?: return emptyList<MessageStub>() to false
        // One dated after [walkedTo] has been looked at.
        all.removeAll { it.listDateMs >= walkedTo && it.stub.dateMs > walkedTo }
        val due =
            all
                .asSequence()
                .takeWhile { it.listDateMs >= walkedTo }
                .take(limit + 1)
                .map { it.stub }
                .toList()
        return due.take(limit) to (due.size > limit)
    }

    fun taken(count: Int) = repeat(count) { waiting?.removeFirst() }

    private suspend fun ask(): ArrayDeque<SentLater>? {
        val stubs = sources.heads.sentLater() ?: indexed() ?: return null
        val later = stubs.map { SentLater(it, listDateOf(it.dateMs, it.dateSentMs)) }
        // As the lists order, so that two of one time do not change places between two pages of these.
        val order =
            compareByDescending<SentLater> { it.listDateMs }
                .thenByDescending { it.stub.ref.id }
                .thenBy { it.stub.ref.kind == MessageKind.MMS }
        return ArrayDeque(later.sortedWith(order))
    }

    // Those the index lists later than the store dates them, as the store has them now. Null for none.
    private suspend fun indexed(): List<MessageStub>? {
        val refs = mutableListOf<MessageRef>()
        var beforeDateMs = Long.MAX_VALUE
        var beforeRow = Long.MAX_VALUE
        do {
            val rows =
                readable {
                    sources.databases.derived {
                        it.lists().listedLate(Long.MIN_VALUE, beforeDateMs, beforeRow, MAX_LIMIT)
                    }
                }.orEmpty()
            refs += rows.map { MessageRef(it.kind, it.providerId) }
            beforeDateMs = rows.lastOrNull()?.listDateMs ?: beforeDateMs
            beforeRow = rows.lastOrNull()?.rowId ?: beforeRow
        } while (rows.size == MAX_LIMIT)
        val stubs = mutableListOf<MessageStub>()
        for (page in refs.chunked(MAX_LIMIT)) {
            stubs += (sources.store.stubsAt(page) as? StoreAnswer.Rows ?: return null).value
        }
        return stubs.takeIf { it.isNotEmpty() }
    }
}

/**
 * The messages of one list, one at a time, newest first. [source] is gone down only as far as the list is read,
 * and every message it gives is laid under the index and the decisions of then. [sentLater] gives besides
 * those listed later than the store dates them, which would be reached too late, so that every list meets a
 * chat's messages in one order. Only ids of the messages given are held, so that none is given twice.
 */
internal class ListWalk(
    private val overlay: StoreOverlay,
    private val source: StubSource,
    private val sentLater: SentLaterQueue,
    private val reading: ListReading,
) {
    private var isSourceRead = false

    /** The date of the last message looked at. Every one not yet looked at is dated at or before it. */
    private var walkedTo = Long.MAX_VALUE
    private var found = ArrayDeque<ListEntry>()

    // Those sent later, a page at a time, down to [walkedTo]. All are listed above the next one to read.
    private var late = ArrayDeque<ListEntry>()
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

    // Null also while one sent later is listed at the time where the walk stands and nothing walked is left to
    // compare it with: messages of that time may still be unread, and go before it.
    private fun takeNewest(): ListEntry? {
        val walked = found.firstOrNull()
        val later = late.firstOrNull() ?: return found.removeFirstOrNull()
        return when {
            walked != null && LIST_ORDER.compare(walked, later) < 0 -> found.removeFirst()
            walked == null && !isSourceRead && later.listDateMs <= walkedTo -> null
            else -> late.removeFirst()
        }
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

    private suspend fun readLate() {
        val (stubs, more) = sentLater.next(walkedTo, reading.pageSize)
        // One whose row turns out to list it lower is met at its own place.
        val entries = overlay.entries(stubs).filter { it.listDateMs >= walkedTo }
        late = ArrayDeque(entries.sortedWith(LIST_ORDER))
        sentLater.taken(stubs.size)
        hasLate = more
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
