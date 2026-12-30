// One look at what was handed to Android and is not yet seen in its list. The worker's.

package com.itoolverse.sabsorted.messaging.alert

private const val LATE_MS = 10_000L

/** How long after a post that is not listed it is posted again, and again before it is given up. */
private const val RETRY_MS = 500L
private const val POSTS = 3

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
        desk.view.forEach { desk.late.remove(it.tag) }
        // The newest first, so that a place goes to it.
        desk.pending.values.sortedByDescending { it.rank }.forEach { item ->
            if (desk.pending[item.tag] === item) look(item)
        }
    }

    /** Without the list nothing can be confirmed; what waits too long is given up. */
    fun runBlind() {
        desk.pending.values.filter { clock.now() - it.at >= RETRY_MS * POSTS }.forEach {
            desk.finish(it.dones, AlertEnd.NOT_SHOWING)
            desk.pending.remove(it.tag)
        }
    }

    private fun look(item: Item) {
        val listed = desk.listed(item.tag)
        if (listed != null && listed.stamp >= item.wantStamp) return arrived(item)
        if (!item.isUpdate) room.fit(item)
        when {
            desk.pending[item.tag] !== item -> {}

            // Android did not take it, so it may sound when it now gets its place.
            item.isDropped && listed == null && desk.places() <= room.capacity -> {
                item.isDropped = false
                item.hasSounded = item.posting.sound
                again(item, item.posting)
            }

            clock.now() - item.at < RETRY_MS -> {}

            item.posts < POSTS -> {
                // A change to one that shows with its old content was shed, so it has not been heard.
                val isShed = item.isUpgrade && listed != null
                again(item, if (isShed) item.posting else item.posting.silent())
            }

            else -> {
                giveUp(item)
            }
        }
    }

    private fun again(
        item: Item,
        posting: Posting,
    ) {
        if (desk.board.isTouched(item.tag)) return
        item.posts++
        item.at = clock.now()
        desk.post(posting)
    }

    private fun arrived(item: Item) {
        if (!item.isUpdate) room.fit(item)
        // A newer post of this tag takes over, and tells those waiting.
        if (desk.pending[item.tag] !== item || desk.board.isTouched(item.tag)) return
        if (!item.isUpdate) summary.forget(item.tag, AlertEnd.SHOWING)
        if (!item.isUpdate) desk.mark(item.tag, true)
        desk.finish(item.dones, AlertEnd.SHOWING)
        desk.pending.remove(item.tag)
        if (!item.isUpdate) room.header(item)
    }

    /** Not listed: a message is counted in the summary, and taken out of it again if it is listed after all. */
    private fun giveUp(item: Item) {
        if (desk.board.isTouched(item.tag)) return
        val isShowing = desk.listed(item.tag) != null
        val isMessage = markedKey(item.tag) != null && !item.isUpdate
        when {
            // Listed, with only a change to it shed.
            isShowing && !item.isUpgrade -> {
                if (isMessage) desk.mark(item.tag, true)
                desk.finish(item.dones, AlertEnd.SHOWING)
            }

            isShowing || !isMessage -> {
                desk.finish(item.dones, AlertEnd.NOT_SHOWING)
            }

            else -> {
                desk.mark(item.tag, false)
                if (desk.isSummaryAllowed) {
                    count(item)
                } else {
                    desk.finish(item.dones, AlertEnd.NOT_SHOWING)
                }
            }
        }
        desk.pending.remove(item.tag)
        // It may still be listed, unless Android was sure to drop it.
        if (!isShowing && !item.isDropped && !item.isUpdate) {
            desk.late[item.tag] = item
            watchUntil = clock.now() + LATE_MS
        }
    }

    private fun count(item: Item) {
        summary.await(setOf(item.tag), item.dones)
        summary.add(item.tag, item.posting.listDateMs, item.wantsSound && !item.hasSounded, item.hasSounded)
        item.dones.clear()
    }
}
