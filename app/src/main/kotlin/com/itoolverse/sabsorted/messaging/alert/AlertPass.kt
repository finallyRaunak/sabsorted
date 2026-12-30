// What a look at the list says of everything handed to Android and not yet seen there. The worker's.

package com.itoolverse.sabsorted.messaging.alert

private const val LATE_MS = 10_000L

/**
 * How long an alert is missed by every look before it is posted again, so that the word of a swipe or a tap
 * arrives first. No longer than this between two looks either, or it may have come and gone unseen.
 */
private const val RETRY_MS = 500L
private const val POSTS = 3

@Suppress("TooManyFunctions") // One small step each, over one alert.
internal class AlertPass(
    private val desk: Desk,
    private val summary: SummaryCount,
    private val room: AlertRoom,
) {
    private val clock = desk.clock

    /** Until then an alert that was given up may still be listed. */
    var watchUntil = 0L
        private set

    fun run() {
        newestFirst().forEach(::look)
        desk.late.filter { desk.listed(it) != null }.forEach {
            desk.late.remove(it)
            if (!summary.isCounted(it)) desk.notes.owe(it, Rank(desk.received[it], 0))
        }
        takeOutShowing()
        if (clock.now() >= watchUntil) desk.late.clear()
    }

    /** Without the list nothing can be confirmed; what waits too long is given up. */
    fun runBlind() {
        desk.waiting.values.filter { clock.now() - it.postedAt >= RETRY_MS * POSTS }.forEach {
            desk.finish(it.dones, AlertEnd.NOT_SHOWING)
            desk.waiting.remove(it.tag)
        }
    }

    /** Posts one again that is due. [urgent]: a code or a last copy, which may take any free place. */
    fun repost(urgent: Boolean): Boolean {
        val item =
            newestFirst().firstOrNull { isUrgent(it) == urgent && isDue(it) && !desk.board.isTouched(it.tag) }
                ?: return false
        val listed = desk.listed(item.tag)
        // In place of one that shows as no code, a code found late has still to sound. Over any other that is
        // listed, only the content changes: without a noise, as it may be swiped away between look and post.
        val isLateCode = listed?.isCode == false && item.posting.isCode && (item.soundsAgain || item.isUpdate)
        val posting =
            if (item.isQuiet || (listed != null && !isLateCode)) {
                item.posting.quiet()
            } else {
                item.posting.repost(again = isLateCode)
            }
        item.posts++
        item.postedAt = clock.now()
        item.missedSince = null
        item.isCancelled = false
        if (listed == null) item.isDropped = false
        desk.post(posting)
        if (!posting.isCode && desk.board.handedAsCode(item.tag) == true) desk.overtaken.add(item.tag)
        return true
    }

    private fun newestFirst() = desk.waiting.values.sortedByDescending { it.rank }

    private fun isUrgent(item: Item) = item.kind == Kind.CODE || item.kind == Kind.LAST_COPY

    // Android has a place for it, without taking one of those kept for what arrives next. One on its way takes
    // a place already, though no look shows it yet.
    private fun hasPlace(item: Item): Boolean {
        val coming =
            desk.waiting.values.count {
                it !== item && !it.isUpdate && !it.isDropped && desk.listed(it.tag) == null
            }
        // Callers may have filled the places since the look.
        return desk.view.size + coming < (if (isUrgent(item)) desk.limit else room.most) &&
            desk.board.hasPlace(item.tag)
    }

    private fun isDue(item: Item): Boolean {
        if (item.posts >= POSTS || desk.board.isUnwanted(item.tag)) return false
        val since = item.missedSince
        return when {
            // Listed with old content: the change was shed.
            desk.listed(item.tag) != null -> clock.now() - item.postedAt >= RETRY_MS

            !hasPlace(item) -> false

            // It was never there, or the app took it down: no word of the person's is under way.
            item.isDropped || item.isCancelled -> true

            else -> since != null && clock.now() - since >= RETRY_MS
        }
    }

    private fun look(item: Item) {
        if (desk.board.isTouched(item.tag) || desk.forsake(item)) return
        val listed = desk.listed(item.tag)
        when {
            listed != null && listed.stamp >= item.posting.stamp -> {
                arrived(item)
            }

            listed == null && item.isUpdate -> {
                desk.waiting.remove(item.tag)
            }

            // Switched off since it was posted: Android took it down, and would drop it again.
            listed == null && !desk.allowed(item.posting) -> {
                desk.waiting.remove(item.tag)
                desk.finish(item.dones, AlertEnd.NOT_ALLOWED)
            }

            else -> {
                if (listed == null) miss(item) else item.missedSince = null
                if (isSpent(item, listed)) giveUp(item, listed)
            }
        }
    }

    private fun miss(item: Item) {
        val now = clock.now()
        if (item.missedSince == null || now - item.lookedAt > RETRY_MS) item.missedSince = now
        item.lookedAt = now
    }

    // Posted as often as it may be, or with no place to be had and nothing that can make one. No place counts
    // only once it has been missed for a while: at the first look, what the callers know is from before it.
    private fun isSpent(
        item: Item,
        listed: Shown?,
    ): Boolean {
        val now = clock.now()
        val isMissedLong = listed == null && item.missedSince?.let { now - it >= RETRY_MS } == true
        return now - item.postedAt >= RETRY_MS &&
            (item.posts >= POSTS || (isMissedLong && !hasPlace(item) && !room.canMakeRoom(item)))
    }

    private fun arrived(item: Item) {
        desk.waiting.remove(item.tag)
        if (item.isUpdate) return
        // Counted before and listed after all: it leaves the count.
        summary.drop(item.tag)
        desk.notes.owe(item.tag, item.rank, item.dones) { summary.settled(item.tag, AlertEnd.SHOWING) }
    }

    private fun giveUp(
        item: Item,
        listed: Shown?,
    ) {
        desk.waiting.remove(item.tag)
        if (listed != null) {
            // Only a change to it was shed. A code found late that never showed as one has not sounded as one.
            val end = if (item.soundsAgain && !listed.isCode) AlertEnd.NOT_SHOWING else AlertEnd.SHOWING
            if (!item.isUpdate) desk.notes.owe(item.tag, item.rank, item.dones, end)
            return
        }
        desk.late.add(item.tag)
        if (!item.isDropped) watchUntil = clock.now() + LATE_MS
        // One noted before was alerted once, and may have been taken away by the person: it is not counted.
        val isCounted = isMessage(item.tag) && desk.isSummaryAllowed && !desk.notes.isWritten(item.tag)
        if (isCounted) {
            summary.add(item.tag, item.posting.listDateMs, isLoud = item.posting.sound, wasShown = false)
            summary.await(setOf(item.tag), item.dones)
        } else {
            desk.finish(item.dones, AlertEnd.NOT_SHOWING)
        }
    }

    // An alert that Android listed late is not counted: it is showing.
    private fun takeOutShowing() {
        summary.tags
            .filter { it !in desk.waiting && it !in desk.leaving && !desk.board.isTouched(it) }
            .forEach { tag ->
                val listed = desk.listed(tag) ?: return@forEach
                summary.drop(tag)
                desk.notes.owe(tag, desk.rank(listed)) { summary.settled(tag, AlertEnd.SHOWING) }
            }
    }
}
