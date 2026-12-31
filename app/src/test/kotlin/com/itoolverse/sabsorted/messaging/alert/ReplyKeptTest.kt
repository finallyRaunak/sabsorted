package com.itoolverse.sabsorted.messaging.alert

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val EARLIER = "made-up earlier text"

/**
 * An answer that was kept as a draft by a process that ended before it could note that. The next one finds the
 * reason to keep it gone, and does not keep it a second time as a message that was not sent.
 */
class ReplyKeptTest {
    // With text in the draft already, the answer goes after it, and does not show at its start.
    private fun ReplyRig.addEarlier() =
        runBlocking { world.sender.drafts.appendFromOutside(ASKED_BY, listOf(ASKED_BY), EARLIER, "earlier") }

    private fun ReplyRig.sent() = world.sends().filter { it.body == ANSWERED }

    /** Kept while [until] lasts, with the open note left behind: then another process, and the reason gone. */
    private fun keptThenEnded(
        start: ReplyRig.() -> Unit,
        end: ReplyRig.() -> Unit,
        next: ReplyRig.() -> Unit,
    ) = ReplyRig().use { rig ->
        rig.add()
        rig.addEarlier()
        rig.start()
        rig.failsNotices = true
        rig.reply()
        rig.failsNotices = false
        rig.restart()
        rig.end()

        rig.next()

        assertEquals("$EARLIER\n$ANSWERED", rig.world.draftText(ASKED_BY))
        assertEquals(emptyList<Any>(), rig.sent())
        assertEquals(listOf(Said.UNSENT), rig.said)
        assertEquals(
            emptyList<Int>(),
            rig.world.radio.handOvers
                .map { it.subId },
        )
    }

    private val reasons: List<Pair<ReplyRig.() -> Unit, ReplyRig.() -> Unit>> =
        listOf(
            { rig: ReplyRig -> rig.privacy = AlertPrivacy(appLock = true) } to
                { rig: ReplyRig -> rig.privacy = AlertPrivacy() },
            { rig: ReplyRig -> rig.isReduced = true } to { rig: ReplyRig -> rig.isReduced = false },
            { rig: ReplyRig -> rig.incoming.ready = false } to { rig: ReplyRig -> rig.incoming.ready = true },
        )

    @Test
    fun atTheNextStartItIsKeptOnceAndToldOnce() =
        reasons.forEach { (start, end) ->
            keptThenEnded(start, end) {
                recover()
                recover()
            }
        }

    @Test
    fun soWhenAndroidGivesTheSameAnswerAgain() =
        reasons.forEach { (start, end) ->
            keptThenEnded(start, end) {
                reply()
                recover()
            }
        }

    @Test
    fun aDeathAnywhereWhileItIsKeptLeavesOneCopy() {
        var point = 0
        var isThrough = false
        while (!isThrough) {
            ReplyRig().use { rig ->
                rig.add()
                rig.makeKey()
                rig.addEarlier()
                rig.privacy = AlertPrivacy(appLock = true)
                rig.world.dieAt = rig.world.points + ++point
                runCatching { rig.reply() }
                isThrough = rig.world.points < rig.world.dieAt
                rig.restart()
                rig.privacy = AlertPrivacy()
                runBlocking { rig.world.sender.recover() }
                rig.recover()

                val isDraft =
                    runBlocking {
                        rig.world.dao
                            .drafts()
                            .any { ANSWERED in it.body }
                    }
                assertTrue("point $point: kept twice", !isDraft || rig.sent().isEmpty())
            }
        }
    }
}
