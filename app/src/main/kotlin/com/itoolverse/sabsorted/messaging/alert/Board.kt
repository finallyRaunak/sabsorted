// What the calling threads and the background worker share, all in memory. Its lock is held for a moment at a
// time: never over a write, a call to Android or a callback.

package com.itoolverse.sabsorted.messaging.alert

/** What a caller leaves for the worker. */
internal sealed class Command(
    val tag: String?,
    val dones: List<(AlertEnd) -> Unit> = emptyList(),
) {
    /** A new notification was handed to Android. */
    class Posted(
        val item: Item,
    ) : Command(item.tag, item.dones.toList())

    /** New content for one that is listed or on its way. */
    class Updated(
        val posting: Posting,
        val kind: Kind,
        val isHanded: Boolean,
    ) : Command(posting.tag)

    class Removed(
        tag: String,
    ) : Command(tag)

    class Dismissed(
        tag: String,
        val stamp: Long,
    ) : Command(tag)

    /** Nothing to post: the message counts as alerted. */
    class Settled(
        tag: String,
        val end: AlertEnd,
        done: (AlertEnd) -> Unit,
    ) : Command(tag, listOf(done))

    /** A missed alert that is listed, on its way or counted already: only its answer is owed. */
    class Missed(
        tag: String,
        done: (AlertEnd) -> Unit,
    ) : Command(tag, listOf(done))

    class Count(
        val keys: List<Pair<AlertKey, Long>>,
        val silent: Set<AlertKey>,
        done: (AlertEnd) -> Unit,
    ) : Command(null, listOf(done))
}

@Suppress("TooManyFunctions") // Each a moment under the one lock.
internal class Board(
    private val limit: Int,
) {
    private val inbox = ArrayDeque<Command>()

    private data class InHand(
        val tag: String,
        val group: String?,
        val isCode: Boolean,
    )

    /** What callers are handing to Android right now. */
    private val inHand = mutableListOf<InHand>()

    /** Taken down, with no call to post it since: each call takes its turn here, in the order they are made. */
    private val removed = mutableSetOf<String>()

    /** What the person swiped or tapped away in this process. */
    private val dismissed = mutableSetOf<String>()

    /** For each tag handed to Android by this process, whether it was a code the last time. */
    private val handed = mutableMapOf<String, Boolean>()

    /** The last alert of each tag that was to be heard: what it showed, and its stamp. */
    private val heard = mutableMapOf<String, Pair<Int, Long>>()

    /** Handed over and not yet seen in the list, as of the worker's last step. */
    private var pending = emptySet<String>()

    /** What Android is believed to hold: our tags, and how many of its own. */
    private val held = mutableSetOf<String>()
    private var others = 0

    /** Alerted, with the note not yet written. */
    private var owing = emptySet<String>()

    /** What the summary counts. Null before the worker has read its file. */
    private var counted: Set<String>? = null
    private var lastStamp = 0L
    private var isRunning = false

    /** Rises with every call, also across processes, as it follows the time since boot. */
    @Synchronized
    fun stamp(now: Long): Long = maxOf(now, lastStamp + 1).also { lastStamp = it }

    /**
     * The stamp a tap or a swipe of the alert about to be posted is told with: [stamp], or the one it had when
     * this says nothing new.
     */
    @Synchronized
    fun heardAs(
        tag: String,
        shows: Int,
        stamp: Long,
    ): Long {
        val kept = heard[tag]?.takeIf { it.first == shows }?.second ?: stamp
        heard[tag] = shows to kept
        return kept
    }

    @Synchronized
    fun heard(tag: String): Long? = heard[tag]?.second

    /** How many callers are handing over right now that [listed] does not show, [tag] apart. */
    @Synchronized
    fun inHandBeside(
        listed: List<String?>,
        tag: String,
    ) = (inHand.map { it.tag }.toSet() - listed.filterNotNull().toSet() - tag).size

    /** A caller is about to hand [tag] to Android. True when Android is sure to drop it: no place is left. */
    @Synchronized
    fun begin(
        tag: String,
        group: String?,
        isCode: Boolean,
    ): Boolean {
        val taken = (held + inHand.map { it.tag }) - tag
        val isDropped = tag !in held && taken.size + others >= limit
        inHand.add(InHand(tag, group, isCode))
        return isDropped
    }

    /** The hand-over is over; [command] is null when Android was not given it. */
    @Synchronized
    fun end(
        posting: Posting,
        command: Command?,
        isDropped: Boolean,
    ) {
        inHand.removeAt(inHand.indexOfFirst { it.tag == posting.tag })
        if (command == null) return
        handed[posting.tag] = posting.isCode
        if (!isDropped) held.add(posting.tag)
        if (command is Command.Posted) pending = pending + posting.tag
        inbox.add(command)
    }

    @Synchronized
    fun add(command: Command) {
        inbox.add(command)
    }

    /**
     * A new call to post [tag]: an earlier removal of it is over. One made from here on stands, also before the
     * post has reached Android.
     */
    @Synchronized
    fun revive(tag: String) {
        removed.remove(tag)
    }

    /** A caller is about to cancel [tag]. Anything the worker had in mind for it no longer holds. */
    @Synchronized
    fun takeDown(tag: String) {
        heard.remove(tag)
        drop(tag)
    }

    /** The caller's cancel is over. */
    @Synchronized
    fun takenDown(tag: String) {
        inbox.add(Command.Removed(tag))
    }

    /**
     * The word of a tap or a swipe of the alert of [tag] stamped [stamp]. False when a newer one has been
     * posted since, going by this process, or else by what is [listed]: the word changes nothing then.
     */
    @Synchronized
    fun dismiss(
        tag: String,
        stamp: Long,
        listed: Long?,
    ): Boolean {
        val newest = heard[tag]?.second ?: listed
        if (newest != null && stamp < newest) return false
        dismissed.add(tag)
        drop(tag)
        return true
    }

    private fun drop(tag: String) {
        removed.add(tag)
        held.remove(tag)
        pending = pending - tag
    }

    @Synchronized
    fun forgetDismissed(tag: String) {
        dismissed.remove(tag)
    }

    @Synchronized
    fun isDismissed(tag: String) = tag in dismissed

    /** Removed, and no call to post it since. */
    @Synchronized
    fun isRemoved(tag: String) = tag in removed

    /** Taken down by the app or the person: it must not be on the screen. */
    @Synchronized
    fun isUnwanted(tag: String) = tag in removed || tag in dismissed

    @Synchronized
    fun handedAsCode(tag: String): Boolean? = if (inHand.any { it.tag == tag && it.isCode }) true else handed[tag]

    @Synchronized
    fun isPending(tag: String) = tag in pending || inHand.any { it.tag == tag }

    @Synchronized
    fun isCounted(tag: String): Boolean? = counted?.contains(tag)

    @Synchronized
    fun isOwing(tag: String) = tag in owing

    @Synchronized
    fun counts(tags: Set<String>) {
        counted = tags
    }

    /** Whether a caller did something to [tag] that the worker has not taken in. */
    @Synchronized
    fun isTouched(tag: String) = inHand.any { it.tag == tag } || inbox.any { it.tag == tag }

    @Synchronized
    fun isComing(group: String) = coming(group).isNotEmpty()

    /** The tags of a chat's group that are on their way. */
    @Synchronized
    fun coming(group: String): List<String> =
        inHand.filter { it.group == group }.map { it.tag } +
            inbox.filterIsInstance<Command.Posted>().filter { it.item.posting.group == group }.map { it.item.tag }

    @Synchronized
    fun drain(): List<Command> = inbox.toList().also { inbox.clear() }

    /**
     * What the worker saw and holds, for callers until its next step. [view] null: Android could not be asked.
     * [waiting]: by tag, whether Android is sure not to have it. [owed]: tags whose note is still to come.
     */
    @Synchronized
    fun publish(
        view: List<Shown>?,
        waiting: Map<String, Boolean>,
        owed: Set<String>,
    ) {
        owing = owed.toSet()
        val arriving = inbox.filterIsInstance<Command.Posted>().map { it.item.tag }
        pending = waiting.keys + arriving
        if (view == null) return
        held.clear()
        view.mapNotNullTo(held) { it.tag }
        held.addAll(waiting.filterValues { !it }.keys + arriving)
        others = view.count { it.tag == null }
    }

    /** True when the caller has to start the worker. */
    @Synchronized
    fun claim(): Boolean = !isRunning.also { isRunning = true }

    /** The worker ends, unless something came in. */
    @Synchronized
    fun release(): Boolean {
        if (inbox.isNotEmpty()) return false
        isRunning = false
        return true
    }

    /** The worker ends whatever is left. */
    @Synchronized
    fun abandon() {
        isRunning = false
        pending = emptySet()
    }
}
