// Posts the app's alerts, asks Android whether each is really listed, and only then notes the message as
// alerted. A call hands the alert to Android on the caller's own thread and returns; everything after that is
// the worker's. No call waits for the worker, and none looks at what is listed unless it has to.
//
// How an alert sounds is Android's business: a sounding message is always handed over to sound "once", so
// Android sounds it when it is not there and keeps quiet when it is. Nothing here guesses whether it was heard.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.parser.AlertChannel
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
    private val worker = PosterWorker(Desk(port, marks, board, clock, limit), file, ::tell)

    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = once(done).let { answer ->
        guarded(answer) {
            board.revive(alert.key.tag)
            if (!isSettled(alert, answer)) hand(alert, answer, isUpgrade = isLateCode(alert))
        }
    }

    override fun postMissed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = once(done).let { answer ->
        guarded(answer) {
            board.revive(alert.key.tag)
            if (!isSettled(alert, answer)) missed(alert, answer)
        }
    }

    // Held back on purpose, or swiped or tapped away: nothing to post.
    private fun isSettled(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ): Boolean {
        val tag = alert.key.tag
        // A code to be heard, where this process never handed the tag over as a code: the swipe was of something
        // else, or of an earlier process's alert, and the code is rung.
        val isToRing = alert.way == AlertWay.SOUND && alert.kind() == Kind.CODE
        if (isToRing && board.handedAsCode(tag) != true) board.forgetDismissed(tag)
        val end =
            when {
                // A last copy is posted for a blocked sender too, without a sound: it is all there is.
                alert.way == AlertWay.HOLD_BACK && alert.kind() != Kind.LAST_COPY -> AlertEnd.HELD_BACK

                // Not posted and not listed, so not to be taken for heard.
                board.isDismissed(tag) -> AlertEnd.HELD_BACK

                else -> return false
            }
        board.add(Command.Settled(tag, end, done))
        return true
    }

    /** A code found in a message whose alert this process handed over as something else. */
    private fun isLateCode(alert: NewAlert) = alert.kind() == Kind.CODE && board.handedAsCode(alert.key.tag) == false

    // One that is listed, on its way or counted is only waited for, unless a code was found in it since.
    private fun missed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        val tag = alert.key.tag
        var isUpgrade = isLateCode(alert)
        var isThere = board.isPending(tag) || board.isOwing(tag) || isCounted(tag)
        if (!isThere) {
            val shown = quietly(emptyList()) { port.list() }.firstOrNull { it.tag == tag }
            isThere = shown != null
            isUpgrade = isUpgrade || (shown != null && !shown.isCode && alert.kind() == Kind.CODE)
        }
        if (isThere && !isUpgrade) {
            board.add(Command.Missed(tag, done))
        } else {
            hand(alert, done, isUpgrade)
        }
    }

    // Until the worker has read the file, only the file knows what an earlier process counted.
    private fun isCounted(tag: String) =
        board.isCounted(tag) ?: quietly(false) { file.read().counted.any { it.tag == tag } }

    private fun hand(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
        isUpgrade: Boolean,
    ) {
        val kind = alert.kind()
        val group = if (kind == Kind.LAST_COPY) null else alert.chatKey?.let(groups::of)
        val sound = alert.way == AlertWay.SOUND
        val stamp = board.stamp(clock.now())
        val again = sound && isUpgrade
        if (!quietly(false) { port.allowed(Posting.Message(alert, group, sound, stamp, again)) }) {
            tell(AlertEnd.NOT_ALLOWED, done)
            return
        }
        // Posted again with nothing new, it is still the alert a tap or a swipe under way is about.
        val heard = board.heardAs(alert.key.tag, listOf(kind, alert.content, alert.body, alert.mark).hashCode(), stamp)
        val posting = Posting.Message(alert, group, sound, stamp, again, heard)
        val item = Item(posting, kind, Rank(alert.receivedElapsedMs, alert.listDateMs))
        item.dones.add(done)
        item.soundsAgain = posting.again
        val command = { isDropped: Boolean -> posted(item, isDropped) }
        if (!handOver(posting, command)) {
            tell(AlertEnd.NOT_SHOWING, done)
        }
    }

    private fun posted(
        item: Item,
        isDropped: Boolean,
    ): Command {
        item.postedAt = if (isDropped) GONE else clock.now()
        return Command.Posted(item)
    }

    /**
     * Gives [posting] to Android, outside every lock, and then the worker what [command] makes of it, told
     * whether Android was sure to drop it for lack of a place.
     */
    private fun handOver(
        posting: Posting,
        command: (isDropped: Boolean) -> Command,
    ): Boolean {
        val isDropped = board.begin(posting.tag, posting.group, posting.isCode)
        var next: Command? = null
        try {
            if (quietly(false) { port.post(posting).let { true } }) next = command(isDropped)
            // Removed, tapped or swiped while it was on its way.
            if (board.isUnwanted(posting.tag)) quietly(Unit) { port.cancel(posting.tag) }
        } finally {
            board.end(posting, next, isDropped)
        }
        return next != null
    }

    override fun count(
        keys: List<Pair<AlertKey, Long>>,
        silent: Set<AlertKey>,
        done: (AlertEnd) -> Unit,
    ) = once(done).let { guarded(it) { board.add(Command.Count(keys, silent, it)) } }

    override fun update(alert: NewAlert) =
        guarded(null) {
            val tag = alert.key.tag
            val shown = if (board.isUnwanted(tag)) null else port.list().firstOrNull { it.tag == tag }
            val isPending = !board.isUnwanted(tag) && board.isPending(tag)
            val group = alert.chatKey?.let(groups::of)
            val stamp = board.stamp(clock.now())
            // Nothing to be heard: the word of the alert it changes still holds for it.
            val heard = board.heard(tag) ?: shown?.heard ?: stamp
            val posting =
                Posting.Message(alert, group, alert.way == AlertWay.SOUND, stamp, heard = heard)
            if ((shown != null || isPending) && port.allowed(posting)) {
                // Posted here only over its like, without a noise. Otherwise the worker posts it: it could be
                // gone by the person's hand with the word of that under way, or a code still to be heard.
                val isHanded = shown != null && shown.isCode == posting.isCode
                val command = Command.Updated(posting, alert.kind(), isHanded)
                if (isHanded) handOver(posting.quiet()) { command } else board.add(command)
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
        // A problem has no time of its own; it is the newest thing there is when it is told. Told again, it
        // is a new one, whatever the person did with the last.
        val now = clock.now()
        val posting = Posting.Problem(key, chatKey, listDateMs = 0, stamp = board.stamp(now))
        if (port.allowed(posting)) {
            board.forgetDismissed(key.tag)
            board.revive(key.tag)
            // Told again it is a new one.
            board.heardAs(key.tag, posting.stamp.hashCode(), posting.stamp)
            val item = Item(posting, Kind.PROBLEM, Rank(now, 0))
            handOver(posting) { isDropped -> posted(item, isDropped) }
        }
    }

    override fun remove(key: AlertKey) =
        guarded(null) {
            board.takeDown(key.tag)
            try {
                quietly(Unit) { port.cancel(key.tag) }
            } finally {
                board.takenDown(key.tag)
            }
        }

    /**
     * The person swiped or tapped the alert with this tag away, the summary's included; [stamp] is the one that
     * alert was posted with ([Posting.heard]). It is settled as seen, and in this process posted again only for a
     * code found since.
     * The word of an alert that a newer one has since replaced changes nothing.
     */
    fun dismissed(
        tag: String,
        stamp: Long,
    ) = guarded(null) {
        // A group's header is never flagged: the next one of the chat would be cancelled, and Android
        // would take its children along. Each of those has its own word.
        if (tag.startsWith(HEADER_PREFIX)) return@guarded
        if (tag != SUMMARY_TAG) {
            // A new process knows the stamp only from the alert itself, if that is still listed.
            val listed =
                if (board.heard(tag) == null) {
                    quietly(null) { port.list().firstOrNull { it.tag == tag }?.heard }
                } else {
                    null
                }
            if (!board.dismiss(tag, stamp, listed)) return@guarded
            // A post made between the person's act and this word of it brought the alert back.
            quietly(Unit) { port.cancel(tag) }
        }
        board.add(Command.Dismissed(tag, stamp))
    }

    override fun isShowing(key: AlertKey): Boolean = quietly(false) { port.list().any { it.tag == key.tag } }

    override fun isShowingAsCode(key: AlertKey): Boolean =
        quietly(false) { port.list().any { it.tag == key.tag && it.isCode } }

    override fun isSounding(channel: AlertChannel): Boolean = quietly(false) { port.sounds(channel) }

    override fun heldShowing(): List<AlertKey.Held> =
        quietly(emptyList()) { port.list().mapNotNull { it.tag?.let(::markedKey) as? AlertKey.Held } }

    private fun once(done: (AlertEnd) -> Unit): (AlertEnd) -> Unit {
        val isTold = AtomicBoolean()
        return { end -> if (isTold.compareAndSet(false, true)) done(end) }
    }

    /** One caller's answer. What it throws is its own, and keeps no other from being told. */
    @Suppress("TooGenericExceptionCaught") // An error goes on to the uncaught handler by way of the executor.
    private fun tell(
        end: AlertEnd,
        done: (AlertEnd) -> Unit,
    ) {
        try {
            quietly(Unit) { done(end) }
        } catch (error: Error) {
            rethrow(error)
        }
    }

    private fun rethrow(error: Error) = quietly(Unit) { executor.execute { throw error } }

    /** An error is not thrown at the caller: it goes to the uncaught handler by way of the worker's thread. */
    @Suppress("TooGenericExceptionCaught")
    private fun guarded(
        done: ((AlertEnd) -> Unit)?,
        work: () -> Unit,
    ) {
        try {
            val isWell = quietly(false) { work().let { true } }
            if (!isWell && done != null) tell(AlertEnd.NOT_SHOWING, done)
            start()
        } catch (error: Error) {
            done?.let { tell(AlertEnd.NOT_SHOWING, it) }
            rethrow(error)
        }
    }

    private fun start() {
        if (!board.claim()) {
            clock.wake()
            return
        }
        // Refused: with the worker claimed and not running, its state is this thread's to settle.
        if (!quietly(false) { executor.execute(worker::run).let { true } }) worker.abandon()
    }
}
