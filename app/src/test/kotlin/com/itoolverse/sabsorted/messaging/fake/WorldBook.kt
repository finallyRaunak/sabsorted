// What happened in a made-up world, as far as the laws of the alerts go, and the checking of them.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import com.itoolverse.sabsorted.messaging.alert.Shown
import com.itoolverse.sabsorted.parser.AlertChannel

/** How often the poster hands one alert to Android before it counts it. */
private const val POSTS = 3

/** The longest a code is taken to wait for a place after it was handed over: a few hangs of the phone. */
private const val WAIT_MS = 100_000L

/** A post Android loses is made good within this, with a note already under way. */
private const val LOST_MS = 3_000L

/** Where the world stands when all is quiet. */
class Quiet(
    val isCalm: Boolean,
    val limit: Int,
    val spare: Int,
)

class WorldBook(
    private val seed: Int,
    private val clock: FakeAlertClock,
    private val android: FakeShownAlerts,
    private val marks: FakeSeenMarks,
    private val file: FakeSummaryFile,
) {
    val faults = mutableListOf<String>()
    private val trace = mutableListOf<String>()
    var isNested: () -> Boolean = { false }
    var hasNoSummary: () -> Boolean = { false }

    val messages = LinkedHashMap<String, NewAlert>()
    private val ends = mutableListOf<MutableList<AlertEnd>>()

    /** No longer to be shown: swiped, tapped, removed, lost by the phone or held back. */
    val gone = mutableSetOf<String>()
    val dismissed = mutableSetOf<String>()

    /** Of those swiped or tapped, the ones a code was found in since: they wait for a place again. */
    val foundSinceSwiped = mutableSetOf<String>()
    val heldBack = mutableSetOf<String>()

    /** Removed or tapped after it was confirmed: nothing may bring it back. */
    val closed = mutableSetOf<String>()

    /** How often each may make a noise by its own alert. */
    val allowedSounds = mutableMapOf<String, Int>()

    /** First posted without a sound, so nothing says they are heard before they are seen. */
    val silentFirst = mutableSetOf<String>()

    /** Taken off the screen by the channel being switched off. */
    val banned = mutableSetOf<String>()

    /** Taken down by a switch before it was noted: its next new noise is not held against it. */
    val toggled = mutableSetOf<String>()

    /** How often each was removed by the app, or reported as swiped or tapped. */
    private val takeDowns = mutableMapOf<String, Int>()

    /** Posted after it was taken down: the poster has to cancel it at once. */
    private val mustBeGone = mutableSetOf<String>()

    var everFailed = false

    /** Cancelled while no summary could count it. */
    val cancelledWithoutSummary = mutableSetOf<String>()
    private val everSummaryOff get() = cancelledWithoutSummary.isNotEmpty() || everBannedSummary

    /** The summary channel, or all, was switched off at some time. */
    var everBannedSummary = false

    /**
     * Shown, and taken down while no summary would show, for a code or a last copy that waited for the place:
     * noted by their own alert.
     */
    val cancelledWithSummaryStuck = mutableSetOf<String>()

    /** A code or a last copy waits for a place: handed over not long ago, and Android shows none for it. */
    fun isAPlaceAwaited() =
        messages.values.any {
            val tag = it.key.tag
            (it.channel == AlertChannel.CODES || tag.startsWith("LAST:")) && android.listedFor(tag) == null &&
                (tag !in dismissed || tag in foundSinceSwiped) && tag !in closed &&
                clock.now() - (handedAt[tag] ?: -WAIT_MS) < WAIT_MS
        }

    /** Alerts whose note as seen was refused. */
    val refused = mutableSetOf<String>()

    /** The stamp of the last alert of each tag that was handed over to be heard. */
    private val heardStamps = mutableMapOf<String, Long>()

    fun heardStamp(tag: String) = heardStamps[tag] ?: 0

    /** When each was last handed over. */
    private val handedAt = mutableMapOf<String, Long>()

    fun handed(posting: Posting) {
        listedAtChoice.remove(posting.tag)
        handedAt[posting.tag] = clock.now()
        heardStamps.merge(posting.tag, posting.heard, ::maxOf)
    }

    /** Law 10. */
    fun cancelledByAnOldWord(tag: String) = fault(10, "$tag cancelled by the word of an older alert", tag)

    /** Law 11: a summary that is not seen listed makes two noises at most. */
    private var summaryNoises = 0
    private var listedSummary = 0L

    fun confirmedBy(listed: List<Shown>) {
        if (listed.any { it.tag == SUMMARY_TAG && it.stamp >= lastPosted }) loudSinceListed = 0
    }

    fun summaryGone(tag: String) {
        if (tag == SUMMARY_TAG) summaryNoises = 0
    }

    /** Tags each posted summary stood for, by its stamp; and all a listed or a sounding one stood for. */
    private val summaries = mutableMapOf<Long, Set<String>>()
    val inListedSummary = mutableSetOf<String>()
    private val heardInSummary = mutableSetOf<String>()

    /** The [Posting.heard] of the first listed summary that stood for each. */
    private val firstToldBy = mutableMapOf<String, Long>()

    /** Those a summary of [heard], or one before it, was seen to stand for. */
    fun toldBy(heard: Long) = firstToldBy.filterValues { it <= heard }.keys

    fun log(line: String) {
        trace.add("$line@${clock.now()}${if (isNested()) " inside" else ""}")
    }

    private fun fault(
        law: Int,
        what: String,
        tag: String? = null,
    ) {
        val about = trace.filter { tag == null || tag in it }.takeLast(14)
        faults.add("law $law seed $seed: $what $about")
    }

    fun done(): (AlertEnd) -> Unit {
        val mine = mutableListOf<AlertEnd>()
        ends.add(mine)
        return { mine.add(it) }
    }

    /** A summary is on its way: it stands for what the file holds now. */
    fun summaryPosted(posting: Posting) {
        val stoodFor =
            file
                .read()
                .counted
                .map { it.tag }
                .toSet()
        summaries[posting.stamp] = stoodFor
        lastPosted = posting.stamp
        if (posting.sound) {
            loud.add(stoodFor)
            loudSinceListed++
        } else if (loudSinceListed >= 2) {
            silenced.addAll(stoodFor)
        }
    }

    /** What each loud summary stood for; and what one stood for that was silent after two loud ones unseen. */
    private val loud = mutableListOf<Set<String>>()
    private var loudSinceListed = 0
    private val silenced = mutableSetOf<String>()
    private var lastPosted = 0L

    /** Every noise, as it is made. */
    fun heard(posting: Posting) {
        if (posting is Posting.Summary) heardInSummary.addAll(summaries[posting.stamp].orEmpty())
        if (posting is Posting.Summary && ++summaryNoises > 2) fault(11, "the summary made a third noise", SUMMARY_TAG)
        if (clock.now() <= (dropped[posting.tag]?.until ?: -1)) dropped.remove(posting.tag)
        if (!posting.again && toggled.remove(posting.tag)) allowedSounds.merge(posting.tag, 1, Int::plus)
    }

    /** Law 9. */
    fun notAtRest() = fault(9, "the worker does not come to rest")

    fun takeDown(tag: String) {
        takeDowns.merge(tag, 1, Int::plus)
    }

    fun takenDown(tag: String) = takeDowns[tag] ?: 0

    /**
     * [tag] was removed or dismissed between the worker's last check and its post: a noise this post made is
     * excused, and the alert has to be gone at the end.
     */
    fun crossed(tag: String) {
        val allowed = allowedSounds[tag] ?: return
        if (android.sounds.count { it == tag } <= allowed) return
        allowedSounds[tag] = allowed + 1
        mustBeGone.add(tag)
    }

    /** Whether the summary counts it, by its file or by what has been listed. */
    fun isCounted(tag: String) = tag in inListedSummary || file.read().counted.any { it.tag == tag }

    /** What the summary on the screen stands for. */
    fun stoodFor(): Set<String> = summaries[android.posting(SUMMARY_TAG)?.stamp].orEmpty()

    fun observe(listed: List<Shown> = android.list()) {
        val summary = listed.firstOrNull { it.tag == SUMMARY_TAG } ?: return
        inListedSummary.addAll(summaries[summary.stamp].orEmpty())
        summaries[summary.stamp].orEmpty().forEach { firstToldBy.putIfAbsent(it, summary.heard) }
        if (summary.stamp != listedSummary) summaryNoises = 0
        listedSummary = summary.stamp
    }

    // Law 1, and law 3 at the moment a message is noted as seen.
    fun checkTold(tag: String) {
        observe()
        if (!wasTold(tag)) fault(1, "$tag noted as seen, never told", tag)
        val alert = messages[tag] ?: return
        val isExcused = alert.way != AlertWay.SOUND || tag in silentFirst || everSummaryOff
        // Android dropped or shed the loud posts of the summary that stood for it, and after the second, with none
        // listed, it is posted silently: two sounds at most.
        val isUnheardByAll = tag in silenced && loud.any { tag in it }
        val wasHeard = tag in android.sounds || tag in heardInSummary
        if (!isExcused && !isUnheardByAll && !wasHeard) {
            fault(3, "$tag noted as seen, never heard", tag)
        }
    }

    private fun wasTold(tag: String) =
        tag in android.everListed || tag in inListedSummary || tag in dismissed || tag in heldBack ||
            (everSummaryOff && tag in android.sounds)

    /** Law 7. */
    fun checkTaken(
        tag: String,
        arrivals: Int,
    ) {
        if (android.holds(tag)) return
        val what = "$tag dropped with ${android.size} kept, $arrivals new"
        // Posted in the middle of something of the worker's, such as a cancel not yet done: it may be dropped, if
        // Android takes it, with its sound, within the time a lost post has (R3).
        if (isNested()) {
            dropped[tag] = Dropped(clock.now() + LOST_MS, what)
        } else {
            fault(7, what, tag)
        }
    }

    private class Dropped(
        val until: Long,
        val what: String,
    )

    private val dropped = mutableMapOf<String, Dropped>()

    /** The laws that hold once all is quiet. */
    fun check(at: Quiet) {
        val now = android.list()
        observe(now)
        val listed = now.mapNotNull { it.tag }.toSet()
        val counted =
            file
                .read()
                .counted
                .map { it.tag }
                .toSet()
        checkSeen(listed, counted)
        checkSounds()
        checkOrder(at, listed)
        checkSummary(listed, counted)
        dropped.forEach { (tag, drop) -> fault(7, drop.what, tag) }
        mustBeGone.filter { it in listed }.forEach { fault(4, "$it was not cancelled after a late post", it) }
        closed.filter { it in listed }.forEach { fault(6, "$it came back", it) }
        ends.forEachIndexed { call, told -> if (told.size != 1) fault(8, "call $call was told $told") }
    }

    // Law 2: what is nowhere is not seen. Switched off, an own alert that was listed, or that a listed summary
    // counted, may stay seen (law 1).
    private fun checkSeen(
        listed: Set<String>,
        counted: Set<String>,
    ) {
        val summary = android.summaryCount ?: 0
        for ((tag, alert) in messages) {
            val isSeen = marks.holds(alert.key)
            val isThere = tag in listed || (tag in counted && summary > 0) || tag in gone
            if (isSeen && !isThere && !isKeptTold(tag)) fault(2, "$tag is nowhere and seen", tag)
            val isLeftUnseen = !everFailed && !isSeen && isThere
            if (isLeftUnseen && tag !in gone) fault(2, "$tag is there and not seen", tag)
        }
    }

    // Also one that its own alert and a listed summary told, whose note would not take: noted when asked again.
    private fun isKeptTold(tag: String) =
        ((everSummaryOff || tag in banned) && (tag in android.everListed || tag in inListedSummary)) ||
            (tag in cancelledWithSummaryStuck && tag in android.everListed) ||
            (tag in refused && tag in android.everListed && tag in inListedSummary)

    // Law 4.
    private fun checkSounds() {
        for (tag in messages.keys) {
            val noises = android.sounds.count { it == tag }
            if (noises > allowedSounds.getValue(tag)) fault(4, "$tag sounded $noises times", tag)
        }
    }

    /** What was listed when each was last taken down. */
    private val listedAtCancel = mutableMapOf<String, Set<String>>()

    /**
     * What the worker had last seen listed when it chose each to give way. The cancel comes later, after a note
     * and perhaps a summary, and more may be listed by then.
     */
    private val listedAtChoice = mutableMapOf<String, Set<String>>()

    fun choosing(
        tag: String,
        lastLook: Set<String>,
    ) {
        listedAtChoice[tag] = lastLook
    }

    fun takingDown(
        tag: String,
        listed: List<Shown>,
    ) {
        listedAtCancel[tag] = listed.mapNotNull { it.tag }.toSet()
    }

    // Law 5.
    private fun checkOrder(
        at: Quiet,
        listed: Set<String>,
    ) {
        if (!at.isCalm || everFailed) return
        if (android.size > at.limit - at.spare) {
            fault(5, "${android.size} listed of ${at.limit}, ${at.spare} to be kept free")
        }
        val codes = messages.values.filter { it.channel == AlertChannel.CODES }
        // A last copy never gives way, so an old one that stands says nothing of the order.
        val rows = codes.filter { it.key is AlertKey.Row && it.key.tag in listed }
        codes
            .filter { it.key.tag !in listed && it.key.tag !in gone }
            .filter { it.key.tag !in banned && !isToldInstead(it.key.tag) }
            .filter { missing ->
                // Only a listed one can give way: an older one that Android had not listed yet could not.
                val then = listedAtChoice[missing.key.tag] ?: listedAtCancel[missing.key.tag]
                rows.any { it.listDateMs < missing.listDateMs && (then == null || it.key.tag in then) }
            }.forEach { fault(5, "${it.key.tag} is newer than a code listed and missing", it.key.tag) }
    }

    // Other alerts took the free place at each of its three posts: a listed summary that sounded counts it.
    private fun isToldInstead(tag: String) =
        (android.droppedFull[tag] ?: 0) >= POSTS && tag in inListedSummary && tag in heardInSummary

    // Law 6.
    private fun checkSummary(
        listed: Set<String>,
        counted: Set<String>,
    ) {
        val summary = android.summaryCount ?: 0
        // With no summary on the screen: one switched off may leave its list behind.
        val isExcused = summary == 0 && everSummaryOff
        if (summary != counted.size && !isExcused &&
            !hasNoSummary()
        ) {
            fault(6, "summary says $summary, counts ${counted.size}")
        }
        counted.filter { it in listed }.forEach { fault(6, "$it is counted and listed", it) }
    }
}
