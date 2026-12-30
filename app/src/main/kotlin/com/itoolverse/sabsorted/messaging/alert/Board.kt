// What the calling threads and the background worker share, all in memory. Its lock is held for a moment at a
// time: never over a write, a call to Android or a callback.

package com.itoolverse.sabsorted.messaging.alert

/** What a caller leaves for the worker. [dones] are those still to be told. */
internal sealed class Command(
    val tag: String?,
    val dones: List<(AlertEnd) -> Unit> = emptyList(),
) {
    /** Handed to Android, or about to be counted as such. */
    class Posted(
        val item: Item,
    ) : Command(item.tag, item.dones.toList())

    class Updated(
        val posting: Posting,
        val kind: Kind,
    ) : Command(posting.tag)

    class Removed(
        tag: String,
    ) : Command(tag)

    class Dismissed(
        tag: String,
        done: ((AlertEnd) -> Unit)? = null,
    ) : Command(tag, listOfNotNull(done))

    class HeldBack(
        tag: String,
        done: (AlertEnd) -> Unit,
    ) : Command(tag, listOf(done))

    class Count(
        val keys: List<Pair<AlertKey, Long>>,
        done: (AlertEnd) -> Unit,
    ) : Command(null, listOf(done))
}

/** What is known of one alert. */
internal class Known(
    val isThere: Boolean,
    val isCode: Boolean,
)

@Suppress("TooManyFunctions") // Each a moment under the one lock.
internal class Board(
    private val limit: Int,
) {
    private val inbox = ArrayDeque<Command>()

    /** A number for each thing a caller did to a tag, so that the worker sees what happened meanwhile. */
    private val numbers = mutableMapOf<String, Long>()
    private var seen = emptyMap<String, Long>()
    private var lastNumber = 0L

    /** Tags and chat groups a caller is handing to Android right now. */
    private val inHand = mutableListOf<Pair<String, String?>>()
    private val removed = mutableSetOf<String>()

    /** As the worker last saw Android's list: our tags, and whether each is a code. Null before its first look. */
    private var listed: Map<String, Boolean>? = null
    private var others = 0
    private val pending = mutableMapOf<String, Boolean>()

    /** Not listed and perhaps holding a place all the same. */
    private var coming = emptySet<String>()
    private var silent = emptySet<String>()
    private var dismissed = emptySet<String>()
    private var lastStamp = 0L
    private var isRunning = false

    @Synchronized
    fun stamp(now: Long): Long = maxOf(now, lastStamp + 1).also { lastStamp = it }

    /** Null when memory knows nothing of it. */
    @Synchronized
    fun known(tag: String): Known? {
        val code = pending[tag] ?: listed?.get(tag)
        return when {
            code != null -> Known(isThere = true, isCode = code)
            listed != null -> Known(isThere = false, isCode = false)
            else -> null
        }
    }

    /**
     * A caller is about to hand [tag] to Android. True when the places were all taken already, so that Android
     * is sure to drop a new one. [listedNow] is the size of the list, for before the worker's first look.
     */
    @Synchronized
    fun begin(
        tag: String,
        group: String?,
        listedNow: Int,
    ): Boolean {
        // The summary counts too: Android's limit knows no difference.
        val taken = (listed?.keys.orEmpty() + pending.keys + coming + inHand.map { it.first }) - tag
        numbers[tag] = ++lastNumber
        removed.remove(tag)
        inHand.add(tag to group)
        return maxOf(taken.size + others, listedNow) >= limit
    }

    /** The hand-over is over; [command] is null when Android was not given it. */
    @Synchronized
    fun end(
        tag: String,
        command: Command?,
    ) {
        inHand.removeAt(inHand.indexOfFirst { it.first == tag })
        command?.let(::add)
    }

    @Synchronized
    fun add(command: Command) {
        if (command is Command.Posted) pending[command.item.tag] = command.item.kind == Kind.CODE
        inbox.add(command)
    }

    /** A caller takes [tag] down, or the person did. Anything the worker had in mind for it no longer holds. */
    @Synchronized
    fun takeDown(tag: String) {
        numbers[tag] = ++lastNumber
        removed.add(tag)
        pending.remove(tag)
        listed = listed?.minus(tag)
        coming = coming - tag
    }

    @Synchronized
    fun isRemoved(tag: String) = tag in removed

    /** Whether a caller did something to [tag] that the worker has not taken into account. */
    @Synchronized
    fun isTouched(tag: String) =
        numbers[tag] != seen[tag] || inHand.any { it.first == tag } || inbox.any { it.tag == tag }

    @Synchronized
    fun isComing(group: String) =
        inHand.any { it.second == group } ||
            inbox.any { it is Command.Posted && it.item.posting.group == group }

    @Synchronized
    fun drain(): List<Command> {
        seen = numbers.toMap()
        return inbox.toList().also { inbox.clear() }
    }

    /** What the worker saw and holds, for callers until its next look. [view] null: Android could not be asked. */
    @Synchronized
    fun publish(
        view: List<Shown>?,
        held: Map<String, Boolean>,
        stillComing: Set<String>,
        silentTags: Set<String>,
        dismissedTags: Set<String>,
    ) {
        if (view != null) {
            listed = view.mapNotNull { shown -> shown.tag?.let { it to shown.isCode } }.toMap()
            others = view.count { it.tag == null }
        }
        pending.clear()
        pending.putAll(held)
        inbox.filterIsInstance<Command.Posted>().forEach { pending[it.item.tag] = it.item.kind == Kind.CODE }
        coming = stillComing
        silent = silentTags
        dismissed = dismissedTags
        val live = listed?.keys.orEmpty() + pending.keys + inHand.map { it.first } + inbox.mapNotNull { it.tag }
        numbers.keys.retainAll(live)
        removed.retainAll(live)
        seen = seen.filterKeys { it in live }
    }

    /** Whether it was heard already, by its own alert or a summary. Null before the worker's first look. */
    @Synchronized
    fun isSilent(tag: String): Boolean? = if (listed == null) null else tag in silent

    @Synchronized
    fun isDismissed(tag: String) = tag in dismissed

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
        pending.clear()
    }
}
