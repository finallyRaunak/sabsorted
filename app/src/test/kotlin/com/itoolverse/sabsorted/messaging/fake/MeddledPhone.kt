// The made-up phone under the poster, where a caller or the person can get in before and after every effect,
// and where a note can fail, be slow or stay away.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.SeenMarks
import com.itoolverse.sabsorted.messaging.alert.Shown
import com.itoolverse.sabsorted.messaging.alert.ShownAlerts
import com.itoolverse.sabsorted.messaging.alert.SummaryFile
import com.itoolverse.sabsorted.messaging.alert.SummaryState
import kotlin.random.Random

private const val HANG_MS = 60_000L
private const val STEP_MS = 100L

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

    /** Android added a header of its own and the poster has not looked since. */
    var isHeaderUnseen = false
    private var depth = 0
    private var isWorking = false

    init {
        android.onSound = book::heard
        book.isNested = { depth > 0 }
        clock.onPause = { deliver() }
    }

    private val port: ShownAlerts =
        object : ShownAlerts {
            override fun allowed(posting: Posting) = android.allowed(posting)

            override fun post(posting: Posting) {
                val takenDown = book.takenDown(posting.tag)
                around {
                    if (posting is Posting.Summary) book.summaryPosted(posting)
                    if (!android.holds(posting.tag)) looked.remove(posting.tag)
                    android.post(posting)
                    // Removed or dismissed between the poster's last check and this post.
                    if (book.takenDown(posting.tag) != takenDown) book.crossed(posting.tag)
                    book.log("  post ${posting.tag} sound=${posting.sound} again=${posting.again}")
                    book.observe()
                }
            }

            override fun cancel(tag: String) {
                val noises = android.sounds.count { it == tag }
                around {
                    // A caller's post that sounded after the poster made up its mind, and is taken down with
                    // the rest: the poster cannot tell it from one Android dropped.
                    if (android.sounds.count { it == tag } > noises) book.toggled.add(tag)
                    android.cancel(tag)
                    book.log("  cancel $tag")
                }
            }

            override fun list(): List<Shown> =
                around {
                    android.list().also { listed ->
                        isHeaderUnseen = false
                        listed.mapNotNullTo(looked) { it.tag }
                        book.observe(listed)
                    }
                }
        }

    private val seenMarks =
        SeenMarks { key, seen ->
            around {
                if (isFailing && random.nextInt(3) == 0) {
                    book.everFailed = true
                    error("made-up failure")
                }
                when (random.nextInt(24)) {
                    0, 1, 2 -> advance(2_000)
                    3 -> hang()
                }
                if (seen) book.checkTold(key.tag)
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

    private fun <T> around(effect: () -> T): T {
        meddle()
        val result = effect()
        meddle()
        return result
    }

    private fun meddle() {
        deliver()
        if (depth > 0 || random.nextInt(14) != 0) return
        depth++
        interrupt()
        depth--
    }

    private var isHung = false

    /** When the last [hang] ended. */
    private var hungUntil: Long? = null

    /** Within [ms] of its end a hang still counts as one: the worker has had no time to look. */
    fun hasNotLookedSinceHang(ms: Long) = isHung || hungUntil?.let { clock.now() - it < ms } == true

    /** An effect that stays away for a long time, while everything else goes on. */
    private fun hang() {
        if (depth > 0) return
        book.log("hang")
        depth++
        isHung = true
        repeat(random.nextInt(1, 6)) {
            interrupt()
            advance(HANG_MS / 4)
        }
        isHung = false
        hungUntil = clock.now()
        depth--
    }

    fun advance(ms: Long) {
        var left = ms
        val onPause = clock.onPause
        clock.onPause = {}
        while (left > 0) {
            clock.pause(minOf(left, STEP_MS))
            left -= STEP_MS
            deliver()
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
        deliver()
        return true
    }
}
