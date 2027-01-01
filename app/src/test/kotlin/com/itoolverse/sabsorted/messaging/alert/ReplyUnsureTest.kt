package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private const val HOURS_MS = 2 * 3_600_000L

/** What is left of an answer does not tell whether it went: it is not sent, and not told as surely not sent. */
class ReplyUnsureTest {
    private val rig = ReplyRig()
    private val world = rig.world

    @After
    fun close() = rig.close()

    // The process ends once the send is handed over, the clock jumps, and Android gives the same intent again.
    private fun handedOverThenGivenAgain(inDoubt: Boolean = false) {
        rig.makeKey()
        rig.add()
        world.atSend = { world.dieAt = world.points + 2 }
        runCatching { rig.reply() }
        world.atSend = {}
        rig.restart()
        val id = world.sends().single().id
        if (inDoubt) runBlocking { world.dao.move(id, SendState.SENDING, SendState.UNKNOWN) }
        world.now += HOURS_MS
        assertEquals(1, world.openReplies().all().size)

        rig.reply()
        rig.recover()
    }

    @Test
    fun oneStillBeingSentIsNotSentAgainAfterTheClockJumped() {
        handedOverThenGivenAgain()

        assertEquals(listOf(ASKED_BY), rig.addresses())
        assertEquals(listOf(SendState.SENDING), world.states())
        assertEquals(emptyList<Said>(), rig.said)
        assertEquals(0, world.openReplies().all().size)
    }

    @Test
    fun norOneThatMayOrMayNotHaveGone() {
        handedOverThenGivenAgain(inDoubt = true)

        assertEquals(listOf(ASKED_BY), rig.addresses())
        assertEquals(listOf(SendState.UNKNOWN), world.states())
        assertEquals(listOf(false), rig.sureness)
    }

    /** An open answer whose notes hold no id, and nothing else of it saved. */
    private fun leftWithoutAnId() {
        rig.makeKey()
        rig.add()
        runBlocking {
            world.lock.lock()
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(rig.want()) }
            waiting.cancel()
            world.lock.unlock()
        }
        val open = world.folderRoot.resolve("open_replies")
        open.writeText(open.readLines().joinToString("") { it.substringBeforeLast(' ') + "\n" })
        world.folderRoot.resolve("quick_replies").delete()
        rig.restart()
    }

    private fun assertKeptInDoubt() {
        repeat(2) {
            rig.recover()
            runBlocking { world.sender.recover() }
        }
        assertEquals(emptyList<String>(), rig.addresses())
        assertEquals(listOf(SendState.UNKNOWN), world.states())
        assertEquals(listOf(Said.UNSENT), rig.said)
        assertEquals(listOf(false), rig.sureness)
        assertEquals(true, rig.isKept())
    }

    @Test
    fun anAnswerWithoutAnIdGivenAgainIsNeverHandedOver() {
        leftWithoutAnId()

        rig.reply()

        assertKeptInDoubt()
    }

    @Test
    fun norIsOneFoundAtTheStartToldAsSurelyNotSent() {
        leftWithoutAnId()

        assertKeptInDoubt()
    }

    @Test
    fun norOneKeptAsTheDraft() {
        leftWithoutAnId()
        rig.privacy = AlertPrivacy(appLock = true)

        rig.recover()

        assertEquals(ANSWERED, world.draftText(ASKED_BY))
        assertEquals(listOf(false), rig.sureness)
    }
}
