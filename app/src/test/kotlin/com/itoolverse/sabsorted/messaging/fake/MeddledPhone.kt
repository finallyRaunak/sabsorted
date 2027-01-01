// The made-up phone under the poster, where a caller or the person can get in before and after every effect,
// and where a note can fail, be slow or stay away.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import com.itoolverse.sabsorted.messaging.alert.SeenMarks
import com.itoolverse.sabsorted.messaging.alert.Shown
import com.itoolverse.sabsorted.messaging.alert.ShownAlerts
import com.itoolverse.sabsorted.messaging.alert.SummaryFile
import com.itoolverse.sabsorted.messaging.alert.SummaryState
import com.itoolverse.sabsorted.parser.AlertChannel
import kotlin.random.Random

private const val HANG_MS = 60_000L
private const val STEP_MS = 100L

/** A summary not listed for this long may have been given up. */
private const val GIVEN_UP_MS = 2_500L

/** Or this many posts of it, fewer than that apart when the count changes, the last of them left this long. */
private const val GIVEN_UP_POSTS = 5
private const val GIVEN_UP_REST_MS = 500L

class MeddledPhone(
    private val random: Random,
    seed: Int,
    val limit: Int,
) {
    private val life = FakeLife()
    val clock = FakeAlertClock()
    val android = FakeShownAlerts(clock, life, limit)
    val marks = FakeSeenMarks(life)
    private val file = FakeSummaryFile(life)
    private val executor = ManualExecutor()
    val book = WorldBook(seed, clock, android, marks, file)

    /** One thing a caller or the person does. */
    var interrupt: () -> Unit = {}

    /** What is due by now, whatever else is going on. */
    var deliver: () -> Unit = {}

    /** Tags that a look of the poster has seen since Android took them in anew. */
    val looked = mutableSetOf<String>()
    var isFailing = false

    /** The phone never lists a summary. */
    var hasNoSummary = false

    private val toLose = mutableSetOf<String>()

    /** The next post of [tag] that is new to Android is lost. */
    fun loseOnce(tag: String) {
        toLose.add(tag)
    }

    private val wasLost = mutableSetOf<String>()

    fun isLostNow(tag: String) = toLose.remove(tag).also { if (it) wasLost.add(tag) }

    fun isToBeLost(tag: String) = tag in toLose

    /** Lost once, and perhaps not yet posted again: a missed alert for it is only waited for. */
    fun hasBeenLost(tag: String) = tag in wasLost

    /** Since when a summary has been posted that no list has shown. */
    private var unlistedSince: Long? = null
    private var unlistedPosts = 0
    private var lastTryAt = 0L
    private var lastSummary = 0L

    /** Android added a header of its own and the poster has not looked since. */
    var isHeaderUnseen = false
    private var depth = 0
    private var isWorking = false
    private var lastLook = emptySet<String>()
    private var isHearing = false

    init {
        android.onSound = book::heard
        book.isNested = { depth > 0 }
        book.hasNoSummary = { hasNoSummary }
        clock.onPause = { hearFromThePerson() }
    }

    private val port: ShownAlerts =
        object : ShownAlerts {
            override fun allowed(posting: Posting) = android.allowed(posting)

            override fun sounds(channel: AlertChannel) = android.sounds(channel)

            override fun post(posting: Posting) {
                val takenDown = book.takenDown(posting.tag)
                // A new alert to be heard: no look has had it yet.
                if (posting.heard > book.heardStamp(posting.tag)) looked.remove(posting.tag)
                book.handed(posting)
                around {
                    if (posting is Posting.Summary) {
                        book.summaryPosted(posting)
                        lastSummary = posting.stamp
                        if (unlistedSince == null) {
                            unlistedSince = clock.now()
                            unlistedPosts = 0
                        }
                        if (++unlistedPosts == GIVEN_UP_POSTS) lastTryAt = clock.now()
                    }
                    if (!android.holds(posting.tag)) looked.remove(posting.tag)
                    android.post(posting)
                    // Removed or dismissed between the poster's last check and this post.
                    if (book.takenDown(posting.tag) != takenDown) book.crossed(posting.tag)
                    book.log("  post ${posting.tag} sound=${posting.sound} again=${posting.again}")
                    book.observe()
                }
            }

            override fun cancel(tag: String) {
                around {
                    val isThere = android.holds(tag)
                    book.takingDown(tag, android.list())
                    android.cancel(tag)
                    if (isThere && ("summary" in android.off || "permission" in android.off)) {
                        book.cancelledWithoutSummary.add(tag)
                    }
                    book.summaryGone(tag)
                    // With the summary given up, what was shown goes noted as such.
                    if (isThere && isSummaryStuck() && book.isAPlaceAwaited()) book.cancelledWithSummaryStuck.add(tag)
                    book.log("  cancel $tag")
                }
            }

            override fun list(): List<Shown> =
                around {
                    android.list().also { listed ->
                        isHeaderUnseen = false
                        if (isTheWorkersLook()) lastLook = listed.mapNotNullTo(mutableSetOf()) { it.tag }
                        // Only the worker's looks count: a caller's tells it nothing.
                        if (isTheWorkersLook()) listed.mapNotNullTo(looked) { it.tag }
                        val isShown = listed.any { it.tag == SUMMARY_TAG && it.stamp >= lastSummary }
                        if (isShown && isTheWorkersLook()) unlistedSince = null
                        if (isTheWorkersLook()) book.confirmedBy(listed)
                        book.observe(listed)
                    }
                }
        }

    private fun isSummaryStuck(): Boolean {
        val since = unlistedSince ?: return false
        val isTried = unlistedPosts >= GIVEN_UP_POSTS && clock.now() - lastTryAt >= GIVEN_UP_REST_MS
        return isTried || clock.now() - since >= GIVEN_UP_MS
    }

    private fun isTheWorkersLook() = isWorking && depth == 0 && !isHearing

    private val seenMarks =
        object : SeenMarks {
            override fun isSeen(key: AlertKey): Boolean? =
                around {
                    if (isFailing && random.nextInt(3) == 0) error("made-up failure")
                    if (random.nextInt(24) == 0) advance(2_000)
                    marks.isSeen(key).also { book.log("  read ${key.tag} seen=$it") }
                }

            override fun set(
                key: AlertKey,
                seen: Boolean,
            ) = around(before = { if (!seen) book.choosing(key.tag, lastLook) }) {
                if (isFailing && random.nextInt(3) == 0) {
                    book.everFailed = true
                    if (seen) book.refused.add(key.tag)
                    error("made-up failure")
                }
                when (random.nextInt(24)) {
                    0, 1, 2 -> advance(2_000)
                    3 -> hang()
                }
                if (seen) {
                    // With the summary given up, what gives way is noted by its own alert.
                    if (isSummaryStuck() && android.holds(key.tag) && book.isAPlaceAwaited()) {
                        book.cancelledWithSummaryStuck.add(key.tag)
                    }
                    book.checkTold(key.tag)
                }
                marks.set(key, seen).also { book.log("  note ${key.tag} seen=$seen") }
            }
        }

    private val summaryFile =
        object : SummaryFile {
            override fun read() = file.read()

            override fun write(state: SummaryState) = around { file.write(state) }
        }

    /** A poster as a new process would have it. */
    fun newPoster() = CheckedPoster(port, seenMarks, summaryFile, { "group$it" }, clock, executor, limit)

    private fun <T> around(
        before: () -> Unit = {},
        effect: () -> T,
    ): T {
        before()
        meddle()
        val result = effect()
        meddle()
        return result
    }

    // Each word is a caller's call, so what it looks at tells the worker nothing.
    private fun hearFromThePerson() {
        val was = isHearing
        isHearing = true
        deliver()
        isHearing = was
    }

    private fun meddle() {
        hearFromThePerson()
        if (depth > 0 || random.nextInt(14) != 0) return
        depth++
        interrupt()
        depth--
    }

    /** An effect that stays away for a long time, while everything else goes on. */
    private fun hang() {
        if (depth > 0) return
        book.log("hang")
        depth++
        repeat(random.nextInt(1, 6)) {
            interrupt()
            advance(HANG_MS / 4)
        }
        depth--
    }

    fun advance(ms: Long) {
        var left = ms
        val onPause = clock.onPause
        clock.onPause = {}
        while (left > 0) {
            clock.pause(minOf(left, STEP_MS))
            left -= STEP_MS
            hearFromThePerson()
        }
        clock.onPause = onPause
    }

    /** The background work runs until it has nothing left. False when it is already running. */
    fun work(): Boolean {
        if (isWorking) return false
        isWorking = true
        clock.rested()
        try {
            executor.runAll()
        } catch (ignored: NeverAtRest) {
            book.notAtRest()
        }
        isWorking = false
        hearFromThePerson()
        return true
    }
}
