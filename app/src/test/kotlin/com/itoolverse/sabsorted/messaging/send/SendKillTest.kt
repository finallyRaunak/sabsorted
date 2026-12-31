package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The process ends at every statement, store call and radio call of the send steps, one run for each. */
class SendKillTest {
    private enum class Work { BOX_WITH_UNDO, BOX, REPLY, RETRY, UNDO, LEAVING }

    @Test
    fun endingAnywhereInASendFromTheBoxWithAnUndoTime() = endEverywhere(Work.BOX_WITH_UNDO)

    @Test
    fun endingAnywhereInASendFromTheBox() = endEverywhere(Work.BOX)

    @Test
    fun endingAnywhereInAReply() = endEverywhere(Work.REPLY)

    @Test
    fun endingAnywhereInAnotherTry() = endEverywhere(Work.RETRY)

    @Test
    fun endingAnywhereInAnUndo() = endEverywhere(Work.UNDO)

    @Test
    fun endingAnywhereInLeavingTheApp() = endEverywhere(Work.LEAVING)

    @Test
    fun endingAnywhereInASendToThree() = endEverywhere(Work.BOX, THREE)

    @Test
    fun endingAnywhereInASendToThreeWithAnUndoTime() = endEverywhere(Work.BOX_WITH_UNDO, THREE)

    private fun SendWorld.prepare(work: Work) {
        undoMs = if (work in listOf(Work.BOX_WITH_UNDO, Work.UNDO, Work.LEAVING)) UNDO_MS else 0
        if (work != Work.REPLY) draft()
        if (work == Work.RETRY) {
            store.refused += StoreCall.SET_BOX
            runBlocking { sender.fromBox(CHAT, listOf(CHAT), 1) }
            store.refused.clear()
            assertEquals(listOf(SendState.FAILED), states())
        }
    }

    private fun SendWorld.act(
        work: Work,
        to: List<String>,
    ) = runBlocking {
        when (work) {
            Work.REPLY -> {
                sender.reply(Reply(CHAT, listOf(CHAT), TEXT, 1))
            }

            Work.RETRY -> {
                sends().single().let { sender.retry(it.id, null, it.attempt) }
            }

            else -> {
                val start = sender.fromBox(CHAT, to, 1)
                if (start is SendStart.Waiting) {
                    when (work) {
                        Work.UNDO -> sender.undo(start.sendIds.first())
                        Work.LEAVING -> sender.leftTheApp()
                        else -> fire()
                    }
                }
            }
        }
    }

    private fun endEverywhere(
        work: Work,
        to: List<String> = listOf(CHAT),
    ) {
        var point = 0
        do {
            point++
            val isDead = SendWorld().use { it.endAt(work, point, to) }
        } while (isDead)
        assertTrue("only $point places", point > MIN_PLACES)
    }

    /** False when the work ran to its end before the [point]th place. */
    private fun SendWorld.endAt(
        work: Work,
        point: Int,
        to: List<String>,
    ): Boolean {
        prepare(work)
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
        val before = sends().associate { it.recipient to it.state }
        val handedBefore = radio.handOvers.size

        restart()
        runBlocking { sender.recover() }

        assertEquals("$where: recovery hands nothing over", handedBefore, radio.handOvers.size)
        val addresses = radio.handOvers.map { it.address }
        assertEquals("$where: handed over twice", addresses.distinct(), addresses)
        assertTable(work, where, to, before)
        // Every sixth place, for the time it takes; what follows a hand-over has its own test.
        if (point % 6 == 0) startAgainAndWaitItOut(where)
        return isDead
    }

    private fun SendWorld.assertTable(
        work: Work,
        where: String,
        to: List<String>,
        before: Map<String, SendState>,
    ) {
        val inBox = draftText() == TEXT
        val inChat = states().any { it != SendState.DRAFT }
        // A reply that was never saved is still with whoever gave it.
        val isUnsavedReply = work == Work.REPLY && before.isEmpty()
        assertEquals("$where: text in one place", !isUnsavedReply, inBox || inChat)
        assertTrue("$where: text in two places", !(inBox && inChat))
        if (before.values.all { it == SendState.DRAFT }) {
            assertEquals(where, emptyList<SendState>(), states())
            assertEquals("$where: row left", 0, store.rows.size)
            return
        }
        assertEquals(
            "$where: one row each",
            to.sorted(),
            store.rows.values
                .map { it.address }
                .sorted(),
        )
        sends().forEach { send ->
            val box = store.rows[send.providerId]?.box
            when (val was = before.getValue(send.recipient)) {
                SendState.UNDO_WAIT, SendState.FAILED -> {
                    assertEquals(where, SendState.FAILED, send.state)
                    assertEquals(where, MessageBox.FAILED, box)
                    assertTrue(where, radio.handOvers.none { it.address == send.recipient })
                }

                // Not known whether it went: it stays so until the wait for a result is over.
                else -> {
                    assertEquals(where, was, send.state)
                }
            }
        }
    }

    private companion object {
        const val MIN_PLACES = 5
        val THREE = listOf(CHAT, "+910000000002", "+910000000003")
    }
}
