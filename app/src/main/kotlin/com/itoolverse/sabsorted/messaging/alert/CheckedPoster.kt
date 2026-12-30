// Posts the app's alerts, asks Android whether each is really listed, and only then notes the message as
// alerted. Posting returns at once; everything after it is done in the background, one step at a time.

package com.itoolverse.sabsorted.messaging.alert

import java.util.concurrent.Executor
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val LOOK_MS = 50L

/** While only watching for an alert that may still be listed late. */
private const val SLOW_LOOK_MS = 500L

@Suppress("TooManyFunctions", "LongParameterList") // Every call of MessageAlerts, and what it stands on.
class CheckedPoster(
    port: ShownAlerts,
    marks: SeenMarks,
    file: SummaryFile,
    private val groups: ChatGroups,
    private val clock: AlertClock,
    private val executor: Executor,
    limit: Int,
) : MessageAlerts {
    private val lock = ReentrantLock()
    private val desk = Desk(port, marks, clock, limit)
    private val summary = SummaryCount(desk, file)
    private val room = AlertRoom(desk, summary)
    private val pass = AlertPass(desk, summary, room)
    private val heldBack = mutableListOf<Pair<String, (AlertEnd) -> Unit>>()
    private var isRunning = false

    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = hand(alert, done, isMissed = false)

    override fun postMissed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = hand(alert, done, isMissed = true)

    private fun hand(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
        isMissed: Boolean,
    ) {
        val once = once(done)
        guarded(once) {
            val kind = alert.kind()
            // A last copy is posted for a blocked sender too, without a sound: it is all there is of the message.
            if (alert.way == AlertWay.HOLD_BACK && kind != Kind.LAST_COPY) {
                heldBack.add(alert.key.tag to once)
            } else {
                show(alert, kind, once, isMissed)
            }
        }
    }

    private fun show(
        alert: NewAlert,
        kind: Kind,
        done: (AlertEnd) -> Unit,
        isMissed: Boolean,
    ) {
        val tag = alert.key.tag
        val listed = desk.view()?.firstOrNull { it.tag == tag }
        val isUpgrade = listed != null && !listed.isCode && kind == Kind.CODE
        val sound = alert.way == AlertWay.SOUND && (listed == null || (isUpgrade && !isMissed))
        val group = if (kind == Kind.LAST_COPY) null else alert.chatKey?.let(groups::of)
        val posting = Posting.Message(alert, group, sound, desk.stamp(), again = sound && isUpgrade)
        if (!desk.allowed(posting)) return desk.finish(listOf(done), AlertEnd.NOT_ALLOWED)
        alert.receivedElapsedMs?.let { desk.received[tag] = it }
        val item = Item(posting, kind, Rank(desk.received[tag], alert.listDateMs), clock.now())
        item.isUpgrade = isUpgrade
        desk.pending[tag]?.let { item.dones.addAll(it.dones) }
        if (!desk.post(posting)) {
            desk.pending.remove(tag)
            return desk.finish(item.dones + done, AlertEnd.NOT_SHOWING)
        }
        item.dones.add(done)
        desk.pending[tag] = item
    }

    override fun count(
        keys: List<Pair<AlertKey, Long>>,
        done: (AlertEnd) -> Unit,
    ) {
        val once = once(done)
        guarded(once) {
            val listed = desk.view()
            listed?.let(summary::notice)
            val view = listed.orEmpty()
            val messages = keys.filter { markedKey(it.first.tag) != null }
            val (showing, others) = messages.partition { key -> view.any { it.tag == key.first.tag } }
            showing.forEach { desk.mark(it.first.tag, true) }
            when {
                others.isEmpty() -> {
                    desk.finish(listOf(once), if (showing.isEmpty()) AlertEnd.COUNTED else AlertEnd.SHOWING)
                }

                !summary.isAllowed() -> {
                    desk.finish(listOf(once), AlertEnd.NOT_ALLOWED)
                }

                else -> {
                    others.forEach { summary.add(it.first.tag, it.second, loud = true) }
                    summary.await(others.mapTo(mutableSetOf()) { it.first.tag }, listOf(once))
                }
            }
        }
    }

    override fun update(alert: NewAlert) =
        guarded(null) {
            val tag = alert.key.tag
            val group = alert.chatKey?.let(groups::of)
            val posting = Posting.Message(alert, group, sound = false, stamp = desk.stamp())
            val item = desk.pending[tag]
            val isShowing = desk.view()?.any { it.tag == tag } == true
            // One not yet listed takes the new content, and keeps its sound.
            item?.posting?.let { item.posting = Posting.Message(alert, group, it.sound, posting.stamp, it.again) }
            if (isShowing && desk.allowed(posting)) {
                desk.post(posting)
                pass.updates[tag] = SentUpdate(posting, clock.now())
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
        if (desk.allowed(posting) && desk.post(posting)) {
            desk.received[key.tag] = now
            desk.pending[key.tag] = Item(posting, Kind.PROBLEM, Rank(now, 0), now)
        }
    }

    override fun remove(key: AlertKey) =
        guarded(null) {
            val tag = key.tag
            desk.pending.remove(tag)?.let { desk.finish(it.dones, AlertEnd.NOT_SHOWING) }
            pass.updates.remove(tag)
            desk.cancel(tag)
            summary.forget(tag, AlertEnd.NOT_SHOWING)
            room.tidyHeaders()
        }

    override fun isShowing(key: AlertKey): Boolean = lock.withLock { desk.view()?.any { it.tag == key.tag } == true }

    private fun once(done: (AlertEnd) -> Unit): (AlertEnd) -> Unit {
        var isTold = false
        return { end ->
            val isFirst = synchronized(this) { !isTold.also { isTold = true } }
            if (isFirst) runCatching { done(end) }
        }
    }

    /** Runs [work] under the lock, then sees to what it left to be done. Nothing gets out. */
    private fun guarded(
        done: ((AlertEnd) -> Unit)?,
        work: () -> Unit,
    ) {
        val finished =
            lock.withLock {
                runCatching(work).onFailure { done?.let { desk.finish(listOf(it), AlertEnd.NOT_SHOWING) } }
                start()
                desk.takeFinished()
            }
        finished.forEach { it() }
    }

    private fun hasWork() =
        desk.pending.isNotEmpty() ||
            pass.updates.isNotEmpty() ||
            heldBack.isNotEmpty() ||
            summary.isBusy ||
            clock.now() < pass.watchUntil

    private fun start() {
        if (isRunning || !hasWork()) return
        isRunning = true
        // Refused work is picked up by the next call. Until then the messages stay not alerted.
        runCatching { executor.execute(::run) }.onFailure { isRunning = false }
    }

    private fun run() {
        var again = true
        while (again) {
            var wait = LOOK_MS
            val finished =
                lock.withLock {
                    runCatching(::step)
                    again = hasWork()
                    isRunning = again
                    val isWatching = desk.pending.isEmpty() && pass.updates.isEmpty() && !summary.isBusy
                    if (isWatching) wait = SLOW_LOOK_MS
                    desk.takeFinished()
                }
            finished.forEach { it() }
            if (again) runCatching { clock.pause(wait) }
        }
    }

    private fun step() {
        heldBack.forEach { (tag, done) ->
            desk.mark(tag, true)
            desk.finish(listOf(done), AlertEnd.HELD_BACK)
        }
        heldBack.clear()
        desk.view()?.let(summary::notice)
        // The newest first, so that a place goes to it.
        desk.pending.values.sortedByDescending { it.rank }.forEach { item ->
            if (desk.pending[item.tag] !== item) return@forEach
            runCatching { pass.look(item) }.onFailure {
                desk.pending.remove(item.tag)
                desk.finish(item.dones, AlertEnd.NOT_SHOWING)
            }
        }
        pass.lookAtUpdates()
        summary.step(room)
        room.tidyHeaders()
    }
}
