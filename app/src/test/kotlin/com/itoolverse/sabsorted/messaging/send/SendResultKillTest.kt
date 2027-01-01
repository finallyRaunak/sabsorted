package com.itoolverse.sabsorted.messaging.send

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OK = -1
private val PEOPLE = listOf(CHAT, "+910000000002", "+910000000003")

/** The process ends at every statement, store call and radio call of what follows a hand-over. */
class SendResultKillTest {
    private enum class Work { SENT, MIXED, DELIVERY, WAIT, LATE, DURING_ANOTHER_TRY }

    @Test
    fun endingAnywhereInTheResultsOfAMessage() = endEverywhere(Work.SENT)

    @Test
    fun endingAnywhereInMixedResultsForSeveralParts() = endEverywhere(Work.MIXED, parts = 2)

    @Test
    fun endingAnywhereInTheResultsForThreePeople() = endEverywhere(Work.SENT, PEOPLE)

    @Test
    fun endingAnywhereInADeliveryReport() = endEverywhere(Work.DELIVERY)

    @Test
    fun endingAnywhereInTheEndOfTheWait() = endEverywhere(Work.WAIT)

    @Test
    fun endingAnywhereInALateResult() = endEverywhere(Work.LATE)

    @Test
    fun endingAnywhereInALateResultWhileAnotherTryRuns() = endEverywhere(Work.DURING_ANOTHER_TRY)

    private fun SendWorld.prepare(
        work: Work,
        to: List<String>,
    ) {
        reports = work == Work.DELIVERY
        draft()
        runBlocking { sender.fromBox(CHAT, to, 1) }
        if (work == Work.DELIVERY) answer(0, OK)
        if (work == Work.LATE || work == Work.DURING_ANOTHER_TRY) waitRunsOut()
        if (work == Work.DURING_ANOTHER_TRY) {
            val send = sends().single()
            runBlocking { sender.retry(send.id, null, send.attempt) }
        }
    }

    private fun SendWorld.act(
        work: Work,
        to: List<String>,
    ) = when (work) {
        Work.MIXED -> answer(0, OK, 1)
        Work.DELIVERY -> report(0, 0)
        Work.WAIT -> waitRunsOut()
        else -> to.indices.forEach { answer(it, OK) }
    }

    private fun endEverywhere(
        work: Work,
        to: List<String> = listOf(CHAT),
        parts: Int = 1,
    ) {
        var point = 0
        do {
            point++
            val isDead = SendWorld().use { it.endAt(work, point, to, parts) }
        } while (isDead)
        assertTrue("only $point places", point > MIN_PLACES)
    }

    private fun SendWorld.endAt(
        work: Work,
        point: Int,
        to: List<String>,
        parts: Int,
    ): Boolean {
        radio.partLength = TEXT.length / parts
        prepare(work, to)
        val handed = radio.handOvers.size
        dieAt = points + point
        val isDead =
            try {
                act(work, to)
                false
            } catch (expected: Killed) {
                true
            }
        dieAt = Int.MAX_VALUE
        val where = "$work at $point"
        val stored = storedResults()

        startAgainAndWaitItOut(where)

        assertKept(where, stored)
        assertEquals("$where: handed over again", handed, radio.handOvers.size)
        return isDead
    }

    private companion object {
        const val MIN_PLACES = 3
    }
}
