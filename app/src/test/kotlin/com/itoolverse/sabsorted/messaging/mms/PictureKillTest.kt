package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A group message with a picture, the process ending at one place after the other. */
class PictureKillTest {
    @Test
    fun aDeathAtAnyStepNeverSendsTwiceAndLosesNothing() {
        listOf(0L, 5_000L).forEach { undoMs ->
            var step = 1
            while (PictureWorld().use { endAt(it, step, undoMs) }) step++
            assertTrue("only $step places to die", step > 20)
        }
    }

    /** False when the run has fewer places than [step]. */
    private fun endAt(
        phone: PictureWorld,
        step: Int,
        undoMs: Long,
    ): Boolean {
        phone.choices = PictureChoices(undoMs = undoMs)
        phone.draft("made up words")
        phone.attach()
        phone.world.dieAt = phone.world.points + step
        val isDead =
            try {
                phone.send()
                if (undoMs > 0) phone.world.fire()
                if (phone.given.isNotEmpty()) phone.answer(0, RESULT_ACCEPTED)
                false
            } catch (ignored: Killed) {
                true
            }
        val where = "undo $undoMs, step $step"
        phone.restart()
        phone.world.waitRunsOut(LONG_AFTER_MS)
        assertTrue("$where: ${phone.given.size} hand-overs", phone.given.size <= 1)
        phone.assertSettled(where)
        val send = phone.sends().singleOrNull()
        if (send != null && send.state != SendState.SENT) retry(phone, where)
        return isDead
    }

    private fun retry(
        phone: PictureWorld,
        where: String,
    ) {
        val send = phone.sends().single()
        val before = phone.given.size
        kotlinx.coroutines.runBlocking { phone.sender.retry(send.id, null, send.attempt) }
        assertEquals("$where: retried", before + 1, phone.given.size)
        assertEquals("$where: retried", listOf("made up words"), phone.given.last().texts)
    }
}

/**
 * After a start that had all it needed: the message is a draft, or it is one send with one whole row that is not
 * hidden; no send waits; and there is no file that nothing needs, and none missing that is needed.
 */
internal fun PictureWorld.assertSettled(where: String) {
    val sends = sends()
    assertTrue("$where: ${sends.map { it.state }}", sends.none { it.state in UNSETTLED })
    val rows = rows()
    assertTrue("$where: a hidden row", rows.none { it.second == DRAFT_BOX })
    assertEquals("$where: rows", sends.size, rows.size)
    val rowsStore = PictureRows(store, world.databasesThere, files)
    sends.forEach { send ->
        if (send.state !in SENT_STATES) {
            val message = checkNotNull(rowsStore.message(send)) { "$where: no file to try again with" }
            assertTrue("$where: row not whole", store.isWhole(send.providerId!!, message) == true)
        }
    }
    val drafted =
        attachmentsOf(draftRow()?.attachmentFiles).map { it.file }.toSet()
    val needed = drafted + sends.filterNot { it.state in SENT_STATES }.flatMap(::filesOf)
    assertEquals("$where: files", needed, fileNames())
}

private const val DRAFT_BOX = 3L
private val SENT_STATES = listOf(SendState.SENT, SendState.DELIVERED)
private val UNSETTLED = listOf(SendState.DRAFT, SendState.UNDO_WAIT, SendState.SENDING)
