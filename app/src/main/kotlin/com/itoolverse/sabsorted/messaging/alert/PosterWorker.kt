// The background work of the poster: one thread at a time, one effect after another.

package com.itoolverse.sabsorted.messaging.alert

private const val LOOK_MS = 50L

/** While only watching for an alert that may still be listed late. */
private const val SLOW_LOOK_MS = 500L
private const val LONGEST_WAIT_MS = 10_000L
private const val DOUBLINGS = 8

@Suppress("TooManyFunctions") // One for each thing a caller can ask, and the loop.
internal class PosterWorker(
    private val desk: Desk,
    private val summary: SummaryCount,
) {
    private val board = desk.board
    private val room = AlertRoom(desk, summary)
    private val pass = AlertPass(desk, summary, room)
    private val todo = ArrayDeque<Command>()

    /** Runs until there is nothing left to do. An error gets out, after everyone waiting was told. */
    @Suppress("TooGenericExceptionCaught") // Those waiting are told whatever ends the work.
    fun run() {
        try {
            var failures = 0
            while (true) {
                todo.addAll(board.drain())
                val isWell = quietly(false) { step() }
                // Nothing is waited for past this, also by callers once the work has stopped.
                if (desk.clock.now() >= pass.watchUntil) desk.late.clear()
                val coming = desk.late.keys + desk.headers.keys
                board.publish(desk.view.takeIf { desk.isViewed }, held(), coming, summary.heard, desk.dismissed.toSet())
                tell()
                failures = if (isWell) 0 else failures + 1
                if (!hasWork() && board.release()) return
                quietly(Unit) { desk.clock.pause(waitAfter(failures)) }
            }
        } catch (error: Throwable) {
            abandon()
            throw error
        }
    }

    /** Settles everything as not showing: the work cannot go on. */
    fun abandon() {
        todo.addAll(board.drain())
        todo.forEach { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        todo.clear()
        desk.pending.values.forEach { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        desk.pending.clear()
        summary.finishWaiting(AlertEnd.NOT_SHOWING)
        summary.stop()
        board.abandon()
        tell()
    }

    private fun tell() = desk.takeFinished().forEach { quietly(Unit, it) }

    private fun held() = desk.pending.values.associate { it.tag to (it.kind == Kind.CODE) }

    private fun hasWork() = desk.pending.isNotEmpty() || summary.isBusy || desk.clock.now() < pass.watchUntil

    private fun waitAfter(failures: Int): Long =
        when {
            failures > 0 -> minOf(LOOK_MS shl minOf(failures - 1, DOUBLINGS), LONGEST_WAIT_MS)
            desk.pending.isEmpty() && !summary.isBusy -> SLOW_LOOK_MS
            else -> LOOK_MS
        }

    /** False when something in it failed. */
    private fun step(): Boolean {
        desk.look()
        desk.isSummaryAllowed = desk.allowed(summary.posting())
        if (desk.isViewed) summary.notice()
        var isWell = desk.isViewed
        while (todo.isNotEmpty()) {
            val command = todo.first()
            val isTaken = quietly(false) { take(command).let { true } }
            if (!isTaken) desk.finish(command.dones, AlertEnd.NOT_SHOWING)
            isWell = isWell && isTaken
            todo.removeFirst()
        }
        if (desk.isViewed) pass.run() else pass.runBlind()
        summary.step(room)
        if (desk.isViewed) room.tidyHeaders()
        // One still counted may yet be listed late, and must then keep its place in the order.
        val live = desk.view.mapNotNull { it.tag }.toSet() + desk.pending.keys + summary.tags
        desk.received.keys.retainAll(live)
        return isWell
    }

    private fun take(command: Command) {
        when (command) {
            is Command.Posted -> posted(command.item)
            is Command.Updated -> updated(command)
            is Command.Removed -> removed(command.tag.orEmpty())
            is Command.Dismissed -> dismissed(command)
            is Command.HeldBack -> heldBack(command)
            is Command.Count -> count(command)
        }
    }

    private fun posted(item: Item) {
        desk.pending[item.tag]?.let { old ->
            item.dones.addAll(0, old.dones)
            item.hasSounded = item.hasSounded || old.hasSounded
            item.isDropped = item.isDropped && !old.hasSounded
            item.hasGiven = old.hasGiven
        }
        item.rank.receivedElapsedMs?.let { desk.received[item.tag] = it }
        desk.dismissed.remove(item.tag)
        desk.late.remove(item.tag)
        desk.pending[item.tag] = item
    }

    private fun updated(command: Command.Updated) {
        val posting = command.posting
        val item =
            desk.pending[posting.tag]
                ?: Item(posting, command.kind, Rank(desk.received[posting.tag], posting.listDateMs), 0).also {
                    it.isUpdate = true
                    it.hasSounded = true
                    desk.pending[posting.tag] = it
                }
        item.posting = posting
        item.wantStamp = posting.stamp
        item.at = desk.clock.now()
    }

    private fun removed(tag: String) {
        desk.late.remove(tag)
        desk.pending.remove(tag)?.let { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        summary.forget(tag, AlertEnd.NOT_SHOWING)
        if (desk.board.isRemoved(tag)) desk.cancel(tag)
    }

    private fun dismissed(command: Command.Dismissed) {
        val tag = command.tag.orEmpty()
        if (tag == SUMMARY_TAG) {
            summary.dismissed()
            desk.view.removeAll { it.tag == tag }
            return
        }
        desk.dismissed.add(tag)
        desk.late.remove(tag)
        desk.mark(tag, true)
        desk.pending[tag]?.let { desk.finish(it.dones, AlertEnd.SHOWING) }
        desk.finish(command.dones, AlertEnd.SHOWING)
        desk.pending.remove(tag)
        summary.forget(tag, AlertEnd.SHOWING)
        desk.view.removeAll { it.tag == tag }
    }

    private fun heldBack(command: Command.HeldBack) {
        desk.mark(command.tag.orEmpty(), true)
        desk.finish(command.dones, AlertEnd.HELD_BACK)
    }

    private fun count(command: Command.Count) {
        val messages = command.keys.filter { markedKey(it.first.tag) != null }
        val (showing, others) = messages.partition { desk.listed(it.first.tag) != null }
        showing.forEach { desk.mark(it.first.tag, true) }
        when {
            others.isEmpty() -> {
                desk.finish(command.dones, if (showing.isEmpty()) AlertEnd.COUNTED else AlertEnd.SHOWING)
            }

            !desk.isSummaryAllowed -> {
                desk.finish(command.dones, AlertEnd.NOT_ALLOWED)
            }

            else -> {
                summary.await(others.mapTo(mutableSetOf()) { it.first.tag }, command.dones)
                others.forEach { summary.add(it.first.tag, it.second, loud = true, hasSounded = false) }
            }
        }
    }
}
