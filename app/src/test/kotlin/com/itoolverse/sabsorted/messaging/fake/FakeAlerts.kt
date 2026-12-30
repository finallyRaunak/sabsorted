// Android's notifications and the rest of what the poster stands on, made up. Time moves only when waited for.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertBuilder
import com.itoolverse.sabsorted.messaging.alert.AlertClock
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.SeenMarks
import com.itoolverse.sabsorted.messaging.alert.Shown
import com.itoolverse.sabsorted.messaging.alert.ShownAlerts
import com.itoolverse.sabsorted.messaging.alert.SummaryFile
import com.itoolverse.sabsorted.messaging.alert.SummaryState
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/** Counts what changes the phone. Once [dieAt] of those are done the process is gone: nothing more takes. */
class FakeLife {
    var dieAt = Int.MAX_VALUE
    var effects = 0

    fun effect() {
        if (effects >= dieAt) error("made-up death")
        effects++
    }
}

class FakeAlertClock : AlertClock {
    private var time = 1_000L
    var onPause: () -> Unit = {}

    override fun now() = time

    override fun pause(ms: Long) {
        time += ms
        onPause()
    }
}

/** Runs what was handed to it when told to. */
class ManualExecutor : Executor {
    private val queue = ArrayDeque<Runnable>()
    var refuses = false

    override fun execute(command: Runnable) {
        if (refuses) throw RejectedExecutionException("made-up refusal")
        queue.add(command)
    }

    fun runAll() {
        while (queue.isNotEmpty()) queue.removeFirst().run()
    }
}

/** A notification as the fake builds it: its channel and nothing else. */
class FakeNotification(
    val channel: String,
)

class FakeAlertBuilder : AlertBuilder<FakeNotification> {
    override fun channelOf(posting: Posting): String =
        when (posting) {
            is Posting.Summary -> "summary"
            is Posting.Problem -> "problems"
            else -> if (posting.isCode) "codes" else "other"
        }

    override fun build(posting: Posting) = FakeNotification(channelOf(posting))
}

/**
 * Android as the app's source reading found it: a new notification over [limit] is dropped without a word; one
 * that replaces another makes a noise only when it says so again; changes that come too fast are shed; cancelling
 * a group's header takes the group with it; and one can be listed late, holding its place and heard before that.
 */
class FakeShownAlerts(
    private val clock: FakeAlertClock,
    private val life: FakeLife = FakeLife(),
    var limit: Int = 50,
    private val builder: AlertBuilder<FakeNotification> = FakeAlertBuilder(),
) : ShownAlerts {
    private class Entry(
        val posting: Posting?,
        val shown: Shown,
        val listedAt: Long,
    )

    private val entries = LinkedHashMap<String, Entry>()

    /** How long after its post a new notification with this tag is listed. */
    var delay: (String) -> Long = { 0 }

    /** Channels the person switched off; "permission" for the permission to post at all. */
    val off = mutableSetOf<String>()

    /** New notifications dropped because every place was taken, by tag. */
    val droppedFull = mutableMapOf<String, Int>()

    /**
     * The person switches [channel] off: Android takes its notifications down, on every release from 8 (with all
     * of them for the permission). Returns their tags.
     */
    fun switchOff(channel: String): List<String> {
        off.add(channel)
        val banned =
            entries.filterValues { entry ->
                channel == "permission" || entry.posting?.let(builder::channelOf) == channel
            }
        banned.keys.toList().forEach(entries::remove)
        return banned.keys.toList()
    }

    /** Changes to a showing notification are shed, as Android does with quick ones. */
    var shedUpdates = 0

    /** When set, more changes than this within a second are shed. */
    var updatesPerSecond: Int? = null
    private val updateTimes = ArrayDeque<Long>()

    /** Run as a post arrives, before Android takes it in. */
    var beforePost: (Posting) -> Unit = {}

    /** Told of every noise as it is made. */
    var onSound: (Posting) -> Unit = {}

    var failsToPost = false
    var failsToList = false

    /** Run first in the call, to hang or to fail it. */
    var onList: () -> Unit = {}
    var listCalls = 0

    /** New notifications with this tag are lost, as when the phone keeps fewer than it says. */
    var drops: (String) -> Boolean = { false }

    /** Every tag Android ever listed. */
    val everListed = mutableSetOf<String>()

    /** Every post, and the tags that made a noise. */
    val posts = mutableListOf<Posting>()
    val sounds = mutableListOf<String>()

    /** Tags in the order they were taken down, also by Android. */
    val cancels = mutableListOf<String>()
    var onCancel: (String) -> Unit = {}

    override fun allowed(posting: Posting) = "permission" !in off && builder.channelOf(posting) !in off

    override fun post(posting: Posting) {
        check(!failsToPost) { "made-up failure" }
        beforePost(posting)
        life.effect()
        posts.add(posting)
        val old = entries[posting.tag]
        // Android drops what is posted to a channel that is switched off, and sheds changes that come too fast.
        if (!allowed(posting) || (old != null && isShed())) return
        if (old == null && entries.size >= limit) droppedFull.merge(posting.tag, 1, Int::plus)
        if (old == null && (entries.size >= limit || drops(posting.tag))) return
        if (posting.sound && (old == null || posting.again)) {
            sounds.add(posting.tag)
            onSound(posting)
        }
        val listedAt = old?.listedAt ?: (clock.now() + delay(posting.tag))
        val shown = Shown(posting.tag, posting.group, clock.now(), posting.isCode, posting.listDateMs, posting.stamp)
        entries[posting.tag] = Entry(posting, shown, listedAt)
    }

    private fun isShed(): Boolean {
        if (shedUpdates > 0) {
            shedUpdates--
            return true
        }
        while (updateTimes.isNotEmpty() && updateTimes.first() <= clock.now() - 1_000) updateTimes.removeFirst()
        val isTooFast = updateTimes.size >= (updatesPerSecond ?: Int.MAX_VALUE)
        if (!isTooFast) updateTimes.add(clock.now())
        return isTooFast
    }

    override fun cancel(tag: String) {
        onCancel(tag)
        life.effect()
        val gone = entries.remove(tag) ?: return
        cancels.add(tag)
        if (gone.posting is Posting.Header) {
            val children = entries.filterValues { it.shown.group == gone.shown.group }.keys.toList()
            children.forEach { entries.remove(it) }
            cancels.addAll(children)
        }
    }

    override fun list(): List<Shown> {
        listCalls++
        onList()
        check(!failsToList) { "made-up failure" }
        val listed = entries.values.filter { it.listedAt <= clock.now() }.map { it.shown }
        listed.mapNotNullTo(everListed) { it.tag }
        return listed
    }

    /** A header Android adds by itself. [tag] is null as the app's reading gives it for one of another id. */
    fun addAndroidHeader(tag: String? = null) {
        val shown = Shown(tag, "made-up-android-group", clock.now(), false, 0, 0)
        entries["android-header-$tag"] = Entry(null, shown, clock.now())
    }

    /** The person swipes it away. */
    fun dismiss(tag: String) {
        entries.remove(tag)
    }

    /** After a restart of the phone. */
    fun clear() = entries.clear()

    val tags get() = list().mapNotNull { it.tag }.toSet()

    fun posting(tag: String): Posting? = entries[tag]?.posting

    /** How long it has been listed; null when it is not. */
    fun listedFor(tag: String): Long? = entries[tag]?.let { clock.now() - it.listedAt }?.takeIf { it >= 0 }

    /** Android has it, listed already or not. */
    fun holds(tag: String) = tag in entries

    /** What the listed summary says, null without one. */
    val summaryCount get() = (posting("SUMMARY") as Posting.Summary?)?.count?.takeIf { "SUMMARY" in tags }

    val size get() = entries.size
}

class FakeSeenMarks(
    private val life: FakeLife = FakeLife(),
) : SeenMarks {
    private val seen = mutableSetOf<String>()

    /** Tags whose writes fail. */
    var fails: (String) -> Boolean = { false }
    var onSet: (String, Boolean) -> Unit = { _, _ -> }
    var writes = 0

    override fun set(
        key: AlertKey,
        seen: Boolean,
    ): Boolean {
        if (fails(key.tag)) return false
        onSet(key.tag, seen)
        life.effect()
        writes++
        if (seen) this.seen.add(key.tag) else this.seen.remove(key.tag)
        return true
    }

    fun isSeen(key: AlertKey) = key.tag in seen
}

class FakeSummaryFile(
    private val life: FakeLife = FakeLife(),
) : SummaryFile {
    private var state = SummaryState()

    /** Run first in a write, to hang it. */
    var onWrite: () -> Unit = {}

    override fun read() = state

    override fun write(state: SummaryState): Boolean {
        onWrite()
        life.effect()
        this.state = state
        return true
    }
}
