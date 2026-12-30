// One look at what was handed to Android and is not yet seen in its list. Used with the poster's lock held.

package com.itoolverse.sabsorted.messaging.alert

private const val LATE_MS = 10_000L

/** How long after a post that is not listed it is posted again, and again before it is given up. */
private const val RETRY_MS = 500L
private const val CODE_TRIES = 3
private const val UPDATE_TRIES = 3

/** A change to a showing alert, until Android lists it. */
internal class SentUpdate(
    val posting: Posting,
    var at: Long,
    var tries: Int = 1,
)

internal class AlertPass(
    private val desk: Desk,
    private val summary: SummaryCount,
    private val room: AlertRoom,
) {
    private val clock = desk.clock
    val updates = mutableMapOf<String, SentUpdate>()

    /** Until then an alert that was given up may still be listed. */
    var watchUntil = 0L
        private set

    fun look(item: Item) {
        val view = desk.view()
        if (view == null) {
            if (clock.now() - item.at >= RETRY_MS * CODE_TRIES) giveUp(item)
            return
        }
        val listed = view.firstOrNull { it.tag == item.tag }
        when {
            listed != null && (!item.isUpgrade || listed.isCode) -> arrived(item, view)
            !item.holdsPlace && listed == null -> takePlace(item, view)
            clock.now() - item.at < RETRY_MS -> Unit
            item.tries == 0 -> again(item)
            isWorthRoom(item) && room.make(item.kind, item.rank, item.tag, force = true) -> again(item)
            else -> giveUp(item)
        }
    }

    // The phone may keep fewer than the table says: then an alert gives way at any count, a few times at most.
    private fun isWorthRoom(item: Item) =
        item.tries < CODE_TRIES && (item.kind == Kind.CODE || item.kind == Kind.LAST_COPY)

    private fun takePlace(
        item: Item,
        view: List<Shown>,
    ) {
        if (room.occupied(view, item.tag) < room.capacity) {
            item.holdsPlace = true
        } else if (room.make(item.kind, item.rank, item.tag)) {
            item.holdsPlace = true
            again(item)
        } else if (item.kind != Kind.LAST_COPY && item.kind != Kind.PROBLEM) {
            giveUp(item)
        } else if (clock.now() - item.at >= RETRY_MS * CODE_TRIES) {
            giveUp(item)
        }
    }

    private fun again(item: Item) {
        item.tries++
        item.at = clock.now()
        desk.post(item.posting)
    }

    private fun arrived(
        item: Item,
        view: List<Shown>,
    ) {
        item.holdsPlace = true
        // It may have taken the summary's place. If nothing older can give it back, it is the one to go.
        if (room.occupied(view, null) > room.capacity) {
            val isRoom = room.make(item.kind, item.rank, item.tag)
            val isMessage = item.kind == Kind.CODE || item.kind == Kind.ORDINARY
            if (!isRoom && isMessage && room.giveWay(item.tag, item.posting.group)) return
        }
        desk.pending.remove(item.tag)
        summary.forget(item.tag, AlertEnd.SHOWING)
        desk.mark(item.tag, true)
        desk.finish(item.dones, AlertEnd.SHOWING)
        room.header(item)
    }

    /** Not listed: a message is counted in the summary, and taken out of it again if it is listed after all. */
    private fun giveUp(item: Item) {
        desk.pending.remove(item.tag)
        val isShowing = desk.view()?.any { it.tag == item.tag } == true
        val isMessage = markedKey(item.tag) != null
        if (isMessage && !isShowing) desk.mark(item.tag, false)
        if (isMessage && !isShowing && summary.isAllowed()) {
            val alert = (item.posting as Posting.Message).alert
            summary.add(item.tag, alert.listDateMs, loud = alert.way == AlertWay.SOUND)
            summary.await(setOf(item.tag), item.dones)
            watchUntil = clock.now() + LATE_MS
        } else {
            desk.finish(item.dones, AlertEnd.NOT_SHOWING)
        }
    }

    fun lookAtUpdates() {
        val view = desk.view() ?: return updates.clear()
        updates.entries.toList().forEach { (tag, update) ->
            val listed = view.firstOrNull { it.tag == tag }
            when {
                listed == null || listed.stamp >= update.posting.stamp -> {
                    updates.remove(tag)
                }

                clock.now() - update.at < RETRY_MS -> {}

                update.tries < UPDATE_TRIES -> {
                    update.tries++
                    update.at = clock.now()
                    desk.post(update.posting)
                }

                else -> {
                    updates.remove(tag)
                }
            }
        }
    }
}
