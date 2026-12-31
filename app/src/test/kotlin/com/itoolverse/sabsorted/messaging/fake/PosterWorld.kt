// Callers and a person, made up, doing things in any order over the made-up phone: also in the middle of
// everything the poster does to it.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import kotlin.random.Random

private const val TURNS = 40

class PosterWorld(
    val seed: Int,
) {
    private val random = Random(seed)
    private val isCalm = seed % 2 == 0
    private val limit = if (seed % 4 < 2) 10 else 15
    private val spare = limit / 5
    private val phone = MeddledPhone(random, seed, limit)
    private val android = phone.android
    private val clock = phone.clock
    private val book = phone.book
    val faults: List<String> get() = book.faults

    private var poster = phone.newPoster()
    private val person: MadeUpPerson = MadeUpPerson(random, phone) { poster }
    private val calls = WorldCalls(random, phone, { person }) { poster }

    init {
        calls.isCalm = isCalm
        calls.spare = spare
        android.delay = { calls.slow[it] ?: 0 }
        android.drops = { it in calls.lost || phone.isLostNow(it) || (it == SUMMARY_TAG && phone.hasNoSummary) }
        android.updatesPerSecond = if (seed % 3 == 0) 5 else null
        android.cancelLag = { if (random.nextInt(8) == 0) random.nextLong(20, 300) else 0 }
        android.changeDelay = { if (it == SUMMARY_TAG && !isSettling) summaryDelay() else 0 }
        // A phone that keeps fewer than its number says, and one that never lists a summary.
        if (!isCalm && seed % 7 == 1) android.limit = limit - random.nextInt(1, 4)
        phone.hasNoSummary = !isCalm && seed % 11 == 3
        // Some such phones have no summary from the start: only the stored marks say what may give way.
        if (!isCalm && seed % 7 == 1 && seed % 5 == 2) {
            android.off.add("summary")
            book.everBannedSummary = true
        }
        phone.interrupt = { act(random.nextInt(ACTIONS)) }
        phone.deliver = person::deliver
    }

    private var isSettling = false

    private fun summaryDelay(): Long =
        when (random.nextInt(12)) {
            0, 1 -> random.nextLong(100, 1_500)
            2 -> random.nextLong(2_000, 9_000)
            else -> 0
        }

    private fun work() {
        if (!phone.work()) return
        calls.arrivals = 0
        // What is cancelled and not yet gone still takes its place.
        calls.hadRoom = android.taken <= limit - spare
    }

    private fun act(action: Int) {
        if (action in POSTS) calls.postNew() else other(action)
    }

    private fun other(action: Int) {
        when (action) {
            in APP_CALLS -> calls.call(action - APP_CALLS.first)
            13 -> person.takeAway("swipe")
            14 -> person.swipeGroup()
            15 -> person.takeAway("tap")
            16 -> if (!isCalm) calls.switch()
            17 -> if (!isCalm) phone.isFailing = !phone.isFailing
            18 -> calls.problem()
            else -> androidsHeader()
        }
    }

    private fun androidsHeader() {
        calls.arrivals++
        android.addAndroidHeader()
        phone.isHeaderUnseen = true
    }

    private fun newProcess() {
        work()
        phone.advance(10_000)
        work()
        // No process starts in the millisecond the last one ended, whose stamps may be a little ahead.
        clock.advance(1_000)
        poster = phone.newPoster()
        calls.newProcess()
    }

    fun play() {
        repeat(TURNS) {
            when (val action = random.nextInt(ACTIONS + 4)) {
                ACTIONS -> newProcess()
                in ACTIONS + 1..ACTIONS + 3 -> phone.advance(random.nextLong(100, 1_000))
                else -> act(action)
            }
            if (random.nextInt(3) != 0) work()
        }
        settle()
        book.check(Quiet(isCalm, limit, spare))
    }

    // Everything healthy again, and one more arrival to set the work going.
    private fun settle() {
        isSettling = true
        phone.isFailing = false
        android.off.clear()
        work()
        phone.advance(5_000)
        val last = calls.message(isCode = false)
        book.log("last ${last.key.tag}")
        calls.arrivals++
        poster.post(last, book.done())
        repeat(2) {
            work()
            phone.advance(20_000)
        }
        work()
        oneMoreEvent()
        // The word of a tap made while all this settled.
        while (person.isHeardFromStill) {
            phone.advance(INTENT_MS)
            person.deliver()
            work()
        }
    }

    // A header Android added after the poster's last call, or a summary given up while it was slow: the next
    // event, of any kind, has to put it right.
    private fun oneMoreEvent() {
        book.log("one more event")
        poster.remove(calls.unused())
        work()
        phone.advance(20_000)
        work()
    }

    private companion object {
        const val ACTIONS = 20
        val POSTS = 0..6
        val APP_CALLS = 7..12
    }
}
