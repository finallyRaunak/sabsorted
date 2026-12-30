// Posts the app's alerts, asks Android whether each is really listed, and only then notes the message as
// alerted. A call hands the alert to Android on the caller's own thread and returns; everything after that is
// the worker's. No call waits for the worker.

package com.itoolverse.sabsorted.messaging.alert

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

@Suppress("TooManyFunctions", "LongParameterList") // Every call of MessageAlerts, and what it stands on.
class CheckedPoster(
    private val port: ShownAlerts,
    marks: SeenMarks,
    private val file: SummaryFile,
    private val groups: ChatGroups,
    private val clock: AlertClock,
    private val executor: Executor,
    limit: Int,
) : MessageAlerts {
    private val board = Board(limit)
    private val desk = Desk(port, marks, board, clock, limit)
    private val worker = PosterWorker(desk, SummaryCount(desk, file))

    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = once(done).let { guarded(it) { hand(alert, it, isMissed = false) } }

    override fun postMissed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = once(done).let { guarded(it) { hand(alert, it, isMissed = true) } }

    private fun hand(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
        isMissed: Boolean,
    ) {
        val tag = alert.key.tag
        val kind = alert.kind()
        when {
            // A last copy is posted for a blocked sender too, without a sound: it is all there is of the message.
            alert.way == AlertWay.HOLD_BACK && kind != Kind.LAST_COPY -> board.add(Command.HeldBack(tag, done))

            isMissed && board.isDismissed(tag) -> board.add(Command.Dismissed(tag, done))

            else -> show(alert, kind, done, isMissed)
        }
    }

    private fun show(
        alert: NewAlert,
        kind: Kind,
        done: (AlertEnd) -> Unit,
        isMissed: Boolean,
    ) {
        val tag = alert.key.tag
        val (known, listedNow) = lookUp(tag)
        val isUpgrade = known.isThere && !known.isCode && kind == Kind.CODE
        val wantsSound = alert.way == AlertWay.SOUND && !(isMissed && wasHeard(tag))
        val sound = wantsSound && (!known.isThere || (isUpgrade && !isMissed))
        val group = if (kind == Kind.LAST_COPY) null else alert.chatKey?.let(groups::of)
        val posting = Posting.Message(alert, group, sound, desk.stamp(), again = sound && isUpgrade)
        if (!desk.allowed(posting)) {
            quietly(Unit) { done(AlertEnd.NOT_ALLOWED) }
            return
        }
        val item = Item(posting, kind, Rank(alert.receivedElapsedMs, alert.listDateMs), clock.now())
        item.dones.add(done)
        item.isUpgrade = isUpgrade
        item.wantsSound = wantsSound
        item.wantStamp = if (known.isThere && !isUpgrade) 0 else posting.stamp
        if (!handOver(posting, listedNow) { isFull -> posted(item, isFull, known.isThere) }) {
            quietly(Unit) { done(AlertEnd.NOT_SHOWING) }
        }
    }

    // One that was there already was heard; a new one that Android was sure to drop was not.
    private fun posted(
        item: Item,
        isFull: Boolean,
        isThere: Boolean,
    ): Command {
        item.isDropped = isFull && !isThere
        item.hasSounded = isThere || (item.posting.sound && !item.isDropped)
        return Command.Posted(item)
    }

    /** From memory, or with one look when memory knows nothing. With it, the size of the list if looked. */
    private fun lookUp(tag: String): Pair<Known, Int> {
        board.known(tag)?.let { return it to 0 }
        val listed = quietly(emptyList()) { port.list() }
        val shown = listed.firstOrNull { it.tag == tag }
        return Known(shown != null, shown?.isCode == true) to listed.count { it.tag != tag }
    }

    private fun wasHeard(tag: String): Boolean =
        board.isSilent(tag)
            ?: quietly(false) { file.read().counted.any { it.tag == tag && it.hasSounded } }

    /** Gives [posting] to Android, outside every lock, and then the worker what [command] makes of it. */
    private fun handOver(
        posting: Posting,
        listedNow: Int,
        command: (isFull: Boolean) -> Command,
    ): Boolean {
        val isFull = board.begin(posting.tag, posting.group, listedNow)
        var next: Command? = null
        try {
            val isPosted = quietly(false) { port.post(posting).let { true } }
            if (isPosted) next = command(isFull)
        } finally {
            board.end(posting.tag, next)
        }
        return next != null
    }

    override fun count(
        keys: List<Pair<AlertKey, Long>>,
        done: (AlertEnd) -> Unit,
    ) = once(done).let { guarded(it) { board.add(Command.Count(keys, it)) } }

    override fun update(alert: NewAlert) =
        guarded(null) {
            val (known, listedNow) = lookUp(alert.key.tag)
            val group = alert.chatKey?.let(groups::of)
            val posting = Posting.Message(alert, group, sound = false, stamp = desk.stamp())
            if (known.isThere && desk.allowed(posting)) {
                handOver(posting, listedNow) { Command.Updated(posting, alert.kind()) }
            }
        }

    override fun replace(
        old: AlertKey,
        new: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = post(new) { end ->
        val isThere = end == AlertEnd.SHOWING || end == AlertEnd.COUNTED || end == AlertEnd.HELD_BACK
        if (isThere && old.tag != new.key.tag) remove(old)
        done(end)
    }

    override fun problem(
        key: AlertKey.Problem,
        chatKey: String?,
    ) = guarded(null) {
        // A problem has no time of its own; it is the newest thing there is when it is told.
        val now = clock.now()
        val posting = Posting.Problem(key, chatKey, listDateMs = 0, stamp = desk.stamp())
        if (desk.allowed(posting)) {
            handOver(posting, 0) { isFull ->
                val item = Item(posting, Kind.PROBLEM, Rank(now, 0), now)
                item.isDropped = isFull
                item.hasSounded = !isFull
                Command.Posted(item)
            }
        }
    }

    override fun remove(key: AlertKey) =
        guarded(null) {
            board.takeDown(key.tag)
            quietly(Unit) { port.cancel(key.tag) }
            board.add(Command.Removed(key.tag))
        }

    /** The person swiped the alert with this tag away, the summary's included. It is settled as seen. */
    fun dismissed(tag: String) =
        guarded(null) {
            if (tag != SUMMARY_TAG) board.takeDown(tag)
            board.add(Command.Dismissed(tag))
        }

    override fun isShowing(key: AlertKey): Boolean = quietly(false) { port.list().any { it.tag == key.tag } }

    private fun once(done: (AlertEnd) -> Unit): (AlertEnd) -> Unit {
        val isTold = AtomicBoolean()
        return { end -> if (isTold.compareAndSet(false, true)) done(end) }
    }

    /** An error is not thrown at the caller: it goes to the uncaught handler by way of the worker's thread. */
    @Suppress("TooGenericExceptionCaught")
    private fun guarded(
        done: ((AlertEnd) -> Unit)?,
        work: () -> Unit,
    ) {
        try {
            quietly(false) { work().let { true } }.also { isWell ->
                if (!isWell) quietly(Unit) { done?.invoke(AlertEnd.NOT_SHOWING) }
            }
            start()
        } catch (error: Error) {
            done?.invoke(AlertEnd.NOT_SHOWING)
            executor.execute { throw error }
        }
    }

    private fun start() {
        if (!board.claim()) return
        // Refused: with the worker claimed and not running, its state is this thread's to settle.
        if (!quietly(false) { executor.execute(worker::run).let { true } }) worker.abandon()
    }
}
