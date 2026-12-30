// What happened in a made-up world, as far as the laws of the alerts go, and the checking of them.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import com.itoolverse.sabsorted.messaging.alert.Shown
import com.itoolverse.sabsorted.parser.AlertChannel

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

    val messages = LinkedHashMap<String, NewAlert>()
    private val ends = mutableListOf<MutableList<AlertEnd>>()

    /** No longer to be shown: swiped, tapped, removed, lost by the phone or held back. */
    val gone = mutableSetOf<String>()
    val dismissed = mutableSetOf<String>()
    val heldBack = mutableSetOf<String>()

    /** Removed or tapped after it was confirmed: nothing may bring it back. */
    val closed = mutableSetOf<String>()

    /** How often each may make a noise by its own alert. */
    val allowedSounds = mutableMapOf<String, Int>()

    /** First posted without a sound, so nothing says they are heard before they are seen. */
    val silentFirst = mutableSetOf<String>()

    /** Cases in which a second noise may be beyond the poster to prevent. Still a fault, but told apart. */
    val tappedUnconfirmed = mutableSetOf<String>()
    val swipedLate = mutableSetOf<String>()

    var everFailed = false
    var everSummaryOff = false
    var isSummaryTapped = false

    /** Tags each posted summary stood for, by its stamp; and all a listed or a sounding one stood for. */
    private val summaries = mutableMapOf<Long, Set<String>>()
    val inListedSummary = mutableSetOf<String>()
    private val heardInSummary = mutableSetOf<String>()

    fun log(line: String) {
        trace.add("$line@${clock.now()}${if (isNested()) " inside" else ""}")
    }

    private fun fault(
        law: Int,
        what: String,
        tag: String? = null,
    ) {
        val about = trace.filter { tag == null || tag in it }.takeLast(14)
        val case =
            when {
                law == 4 && tag in tappedUnconfirmed -> " [tapped before it was confirmed]"
                law == 4 && tag in swipedLate -> " [swiped after a late listing]"
                else -> ""
            }
        faults.add("law $law$case seed $seed: $what $about")
    }

    fun done(): (AlertEnd) -> Unit {
        val mine = mutableListOf<AlertEnd>()
        ends.add(mine)
        return { mine.add(it) }
    }

    /** A summary is on its way: it stands for what the file holds now. */
    fun summaryPosted(posting: Posting) {
        summaries[posting.stamp] =
            file
                .read()
                .counted
                .map { it.tag }
                .toSet()
    }

    fun summaryHeard(posting: Posting) {
        if (posting is Posting.Summary) heardInSummary.addAll(summaries[posting.stamp].orEmpty())
    }

    /** What the summary on the screen stands for. */
    fun stoodFor(): Set<String> = summaries[android.posting(SUMMARY_TAG)?.stamp].orEmpty()

    fun observe(listed: List<Shown> = android.list()) {
        val summary = listed.firstOrNull { it.tag == SUMMARY_TAG } ?: return
        inListedSummary.addAll(summaries[summary.stamp].orEmpty())
    }

    // Law 1, and law 3 at the moment a message is noted as seen.
    fun checkTold(tag: String) {
        observe()
        val isTold = tag in android.everListed || tag in inListedSummary || tag in dismissed || tag in heldBack
        if (!isTold && !(everSummaryOff && tag in android.sounds)) fault(1, "$tag noted as seen, never told", tag)
        val alert = messages[tag] ?: return
        val isExcused = alert.way != AlertWay.SOUND || tag in silentFirst || everSummaryOff
        if (!isExcused && tag !in android.sounds && tag !in heardInSummary) {
            fault(3, "$tag noted as seen, never heard", tag)
        }
    }

    /** Law 7. */
    fun checkTaken(
        tag: String,
        arrivals: Int,
    ) {
        if (!android.holds(tag)) fault(7, "$tag dropped with ${android.size} kept, $arrivals new", tag)
    }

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
        closed.filter { it in listed }.forEach { fault(6, "$it came back", it) }
        ends.forEachIndexed { call, told -> if (told.size != 1) fault(8, "call $call was told $told") }
    }

    // Law 2: what is nowhere is not seen. With the summary off, what had sounded may stay seen.
    private fun checkSeen(
        listed: Set<String>,
        counted: Set<String>,
    ) {
        val summary = android.summaryCount ?: 0
        for ((tag, alert) in messages) {
            val isSeen = marks.isSeen(alert.key)
            val isThere = tag in listed || (tag in counted && summary > 0) || tag in gone
            val isKeptHeard = everSummaryOff && tag in android.sounds
            if (isSeen && !isThere && !isKeptHeard) fault(2, "$tag is nowhere and seen", tag)
            val isLeftUnseen = !everFailed && !isSeen && isThere
            if (isLeftUnseen && tag !in gone) fault(2, "$tag is there and not seen", tag)
        }
    }

    // Law 4.
    private fun checkSounds() {
        for (tag in messages.keys) {
            val noises = android.sounds.count { it == tag }
            if (noises > allowedSounds.getValue(tag)) fault(4, "$tag sounded $noises times", tag)
        }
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
        val oldest = codes.filter { it.key.tag in listed }.minOfOrNull { it.listDateMs } ?: return
        codes
            .filter { it.listDateMs > oldest && it.key.tag !in listed && it.key.tag !in gone }
            .forEach { fault(5, "${it.key.tag} is newer than a code listed and missing", it.key.tag) }
    }

    // Law 6.
    private fun checkSummary(
        listed: Set<String>,
        counted: Set<String>,
    ) {
        val summary = android.summaryCount ?: 0
        // With no summary on the screen: one tapped away, or switched off, may leave its list behind.
        val isExcused = summary == 0 && (isSummaryTapped || everSummaryOff)
        if (summary != counted.size && !isExcused) fault(6, "summary says $summary, counts ${counted.size}")
        counted.filter { it in listed }.forEach { fault(6, "$it is counted and listed", it) }
    }
}
