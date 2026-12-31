package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.AckState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val BODY = "Hello, made up"
private const val MIN_PLACES = 40
private const val ROUNDS = 6

internal enum class Way { PLAIN, REFUSED_ONCE, SINGLE_PART }

/**
 * The process ends before and after every statement, write, call and delete, one run for each. A class for each
 * way, so that each stays quick.
 */
abstract class DownloadKillRuns internal constructor(
    private val way: Way,
) {
    @Test
    fun endingAnywhereFromTheFetchToTheAnswer() = endEverywhere()

    private fun endEverywhere() {
        var point = 0
        do {
            point++
            val isDead = DownloadWorld().use { it.endAt(way, point) }
        } while (isDead)
        assertTrue("only $point places", point > MIN_PLACES)
    }

    private fun DownloadWorld.bytes(way: Way) =
        if (way == Way.SINGLE_PART) singlePartMessage(BODY) else textMessage(BODY)

    /** False when the work ran to its end before the [point]th place. */
    private fun DownloadWorld.endAt(
        way: Way,
        point: Int,
    ): Boolean {
        val where = "$way at $point"
        port.onSend = { assertEquals("$where: answered before the message was there", 1, inbox().size) }
        val notice = notice()
        note(notice) { copy(starredAt = 5, decidedAt = 5, decidedSeq = 1) }
        if (way == Way.REFUSED_ONCE) tables.refusedMessages = 1
        dieAt = points + point
        val isDead =
            try {
                fetch(notice)
                answer(bytes(way))
                if (way == Way.REFUSED_ONCE) recover()
                sent()
                false
            } catch (expected: Killed) {
                true
            }
        restart()
        settle(way)

        assertDone(where)
        assertEquals("$where body", BODY, inbox().single().body)
        val new = MessageRef(MessageKind.MMS, inbox().single().ref.id)
        assertEquals("$where star", 5L, notesAt(new).single().starredAt)
        assertEquals("$where note left behind", 0, notesAt(notice).size)
        assertEquals("$where answer", AckState.SENT, row().ackState)
        val asked = port.fetches.map { it.address }
        assertEquals("$where: asked twice for one attempt", asked.distinct(), asked)
        assertTrue("$where: ${asked.size} fetches", asked.size <= 2)
        return isDead
    }

    // Time passes, the phone's clock of running time too, and Android answers what it was asked.
    private fun DownloadWorld.settle(way: Way) {
        var answered = 0
        repeat(ROUNDS) {
            recover()
            if (port.fetches.size > answered) {
                answered = port.fetches.size
                // A new attempt has a file of its own, which Android has yet to write.
                if (row().newProviderId == null && port.fetches.last().file !in fileNames()) answer(bytes(way))
            }
            if (port.answers.isNotEmpty() && row().ackState == AckState.DUE) sent()
            now += 11 * MINUTE
            port.elapsed += 11 * MINUTE
        }
    }
}

class DownloadKillTest : DownloadKillRuns(Way.PLAIN)

class DownloadKillRefusedTest : DownloadKillRuns(Way.REFUSED_ONCE)

class DownloadKillSinglePartTest : DownloadKillRuns(Way.SINGLE_PART)
