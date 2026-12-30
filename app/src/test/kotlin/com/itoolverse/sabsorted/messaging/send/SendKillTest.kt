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

    private fun SendWorld.act(work: Work) =
        runBlocking {
            when (work) {
                Work.REPLY -> {
                    sender.reply(Reply(CHAT, listOf(CHAT), TEXT, 1))
                }

                Work.RETRY -> {
                    sender.retry(sends().single().id, null)
                }

                else -> {
                    val start = sender.fromBox(CHAT, listOf(CHAT), 1)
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

    private fun endEverywhere(work: Work) {
        var point = 0
        do {
            point++
            val isDead = SendWorld().use { it.endAt(work, point) }
        } while (isDead)
        assertTrue("only $point places", point > MIN_PLACES)
    }

    /** False when the work ran to its end before the [point]th place. */
    private fun SendWorld.endAt(
        work: Work,
        point: Int,
    ): Boolean {
        prepare(work)
        dieAt = points + point
        val isDead =
            try {
                act(work)
                false
            } catch (expected: Killed) {
                true
            }
        dieAt = Int.MAX_VALUE
        val where = "$work at $point"
        val before = states().singleOrNull()
        val handedBefore = radio.handOvers.size

        restart()
        runBlocking { sender.recover() }

        assertEquals("$where: recovery hands nothing over", handedBefore, radio.handOvers.size)
        assertTrue("$where: handed over twice", radio.handOvers.size <= 1)
        assertTable(work, where, before)
        return isDead
    }

    private fun SendWorld.assertTable(
        work: Work,
        where: String,
        before: SendState?,
    ) {
        val inBox = draftText() == TEXT
        val inChat = states().any { it != SendState.DRAFT }
        // A reply that was never saved is still with whoever gave it.
        val isUnsavedReply = work == Work.REPLY && before == null
        assertEquals("$where: text in one place", !isUnsavedReply, inBox || inChat)
        assertTrue("$where: text in two places", !(inBox && inChat))
        assertTrue("$where: two rows", store.rows.size <= 1)
        when (before) {
            null, SendState.DRAFT -> {
                assertEquals(where, emptyList<SendState>(), states())
                assertEquals("$where: row left", 0, store.rows.size)
            }

            SendState.UNDO_WAIT, SendState.FAILED -> {
                assertEquals(where, listOf(SendState.FAILED), states())
                assertEquals(where, listOf(MessageBox.FAILED), boxes())
                assertEquals(where, 0, radio.handOvers.size)
            }

            // Not known whether it went: it stays so until the wait for a result is over.
            else -> {
                assertEquals(where, listOf(before), states())
                assertEquals(where, 1, store.rows.size)
            }
        }
    }

    private companion object {
        const val MIN_PLACES = 5
    }
}
