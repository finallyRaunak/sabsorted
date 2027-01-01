package com.itoolverse.sabsorted.messaging.alert

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private const val OVER_A_WEEK_MS = 8 * 86_400_000L

/** An answer an ended process left, and what is not to be taken for a word about it. */
class ReplyOldAnswerTest {
    private val rig = ReplyRig()
    private val world = rig.world

    @After
    fun close() = rig.close()

    // The process ends before the send is handed over, and the phone is off for over a week.
    private fun leftLongAgo() {
        rig.makeKey()
        rig.add()
        world.atParts = { world.dieAt = world.points + 1 }
        runCatching { rig.reply() }
        world.atParts = {}
        rig.restart()
        world.now += OVER_A_WEEK_MS
    }

    private fun openAnswers() = world.openReplies().all().size

    @Test
    fun oneThatCannotBeDealtWithAfterAWeekIsToldAsNotSentAndDropped() {
        leftLongAgo()
        world.failsDatabaseCall = { true }

        rig.recover()

        assertEquals(listOf(Said.LOST), rig.said)
        assertEquals(0, openAnswers())
    }

    @Test
    fun itStaysWhileItCannotBeTold() {
        leftLongAgo()
        world.failsDatabaseCall = { true }
        rig.failsNotices = true

        rig.recover()

        assertEquals(1, openAnswers())
        rig.failsNotices = false
        rig.recover()
        assertEquals(listOf(Said.LOST), rig.said)
        assertEquals(0, openAnswers())
    }

    @Test
    fun oneThatCanStillBeKeptAfterAWeekIsKept() {
        leftLongAgo()

        rig.recover()

        assertEquals(listOf(Said.UNSENT), rig.said)
        assertEquals(true, rig.isKept())
        assertEquals(0, openAnswers())
    }

    @Test
    fun draftsThatCannotSayWhetherTheyTookAnAnswerDoNotHoldItBack() {
        rig.add()
        rig.draftsAreSilent = true

        rig.reply()

        assertEquals(listOf(ASKED_BY), rig.addresses())
    }
}
