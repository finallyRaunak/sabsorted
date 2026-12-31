// The background work of the poster: one thread at a time. At each step it looks at what Android lists, takes
// in what the callers left, and then does one thing: one post, one cancel, one note or one write of the file.

package com.itoolverse.sabsorted.messaging.alert

private const val LOOK_MS = 50L

/** While only watching for an alert that may still be listed late. */
private const val SLOW_LOOK_MS = 500L
private const val LONGEST_WAIT_MS = 10_000L
private const val DOUBLINGS = 8

internal class PosterWorker(
    private val desk: Desk,
    file: SummaryFile,
    private val tell: (AlertEnd, (AlertEnd) -> Unit) -> Unit,
) {
    private val board = desk.board
    private val summary = SummaryCount(desk, file)
    private val room = AlertRoom(desk, summary)
    private val pass = AlertPass(desk, summary, room)
    private val intake = Intake(desk, summary)

    /** Runs until there is nothing left to do. An error gets out, after everyone waiting was told. */
    @Suppress("TooGenericExceptionCaught") // Those waiting are told whatever ends the work.
    fun run() {
        try {
            summary.start()
            room.start()
            var failures = 0
            while (true) {
                val isWell = step()
                failures = if (desk.isViewed) 0 else failures + 1
                publish()
                tellAll()
                if (isWell && desk.isViewed) continue
                if (!isBusy() && board.release()) return
                quietly(Unit) { desk.clock.pause(waitAfter(failures)) }
            }
        } catch (error: Throwable) {
            abandon()
            throw error
        }
    }

    /** True when something was done, so that there may be more to do at once. */
    private fun step(): Boolean {
        desk.look()
        summary.read()
        desk.isSummaryAllowed = desk.allowed(summary.posting())
        intake.takeIn()
        if (!desk.isViewed) {
            pass.runBlind()
            summary.runBlind()
            return desk.notes.writeOne()
        }
        summary.look()
        pass.run()
        return act()
    }

    // Something urgent that is not there goes first: nothing slow is begun but what gets it there. Then what
    // arrives: its place, then its note, then everything else.
    private fun act(): Boolean {
        val urgent = pass.urgent()
        if (urgent.isNotEmpty()) return pass.hurry(urgent)
        return room.cancelReady() ||
            room.tidyHeader() ||
            room.makeRoom() ||
            pass.repost() ||
            desk.notes.writeOne() ||
            summary.save() ||
            summary.step() ||
            room.header()
    }

    private fun isBusy() =
        desk.waiting.isNotEmpty() ||
            desk.leaving.isNotEmpty() ||
            desk.notes.isOwing ||
            summary.isAwaiting ||
            desk.clock.now() < pass.watchUntil

    private fun waitAfter(failures: Int): Long =
        when {
            failures > 0 -> minOf(LOOK_MS shl minOf(failures - 1, DOUBLINGS), LONGEST_WAIT_MS)
            desk.waiting.isEmpty() && desk.leaving.isEmpty() && !summary.isAwaiting -> SLOW_LOOK_MS
            else -> LOOK_MS
        }

    private fun publish() {
        val waiting = desk.waiting.values.filter { !it.isUpdate }
        val gone = waiting.associate { it.tag to it.isGone }
        board.publish(desk.view.takeIf { desk.isViewed }, gone, desk.notes.owing)
    }

    /** Settles everything as not showing: the work cannot go on. */
    fun abandon() {
        board.drain().forEach { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        desk.waiting.values.forEach { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
        desk.waiting.clear()
        desk.leaving.clear()
        desk.pressing.clear()
        desk.late.clear()
        desk.notes.abandon()
        summary.finishWaiting(AlertEnd.NOT_SHOWING)
        board.abandon()
        tellAll()
    }

    private fun tellAll() = desk.takeFinished().forEach { tell(it.first, it.second) }
}
