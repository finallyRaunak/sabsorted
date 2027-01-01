package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private const val RESPOND_VIA_MESSAGE = "android.intent.action.RESPOND_VIA_MESSAGE"
private const val CALLER = "+910000000001"
private const val TEXT_EXTRA = "android.intent.extra.TEXT"
private const val HOURS_MS = 2 * 3_600_000L

/** A request given again where its notes no longer tell whether the reply went. */
class QuickReplyAgainTest {
    private val world = SendWorld()
    private var quick = world.newQuickReply()

    @After
    fun close() = world.close()

    private fun call(isAgain: Boolean = false) =
        replyCall(
            OutsideIntent(RESPOND_VIA_MESSAGE, "smsto:$CALLER", mapOf(TEXT_EXTRA to TEXT)::get) { null },
            isAgain,
            world.radio.elapsed,
        )

    private fun deliver(call: ReplyCall = call()) = runBlocking { quick.handle(call) {} }

    private fun again() {
        world.restart()
        quick = world.newQuickReply()
        deliver(call(isAgain = true))
    }

    private fun oneSim() = world.radio.takeOut(2)

    private fun sims() = world.radio.handOvers.map { it.subId }

    private fun theirRows() =
        world.store.rows.values
            .filter { it.body == TEXT }

    // Ends the process where the date of the message is asked for.
    private fun endingAtTheDate() =
        object : ReplySends by world.sender.replies {
            override suspend fun stamp(): ReplyStamp = throw Killed()
        }

    // The process ends once the send is handed over, and the request comes again.
    private fun handedOverAndEnded() {
        oneSim()
        world.atSend = { world.dieAt = world.points + 2 }
        runCatching { deliver() }
        world.atSend = {}
        world.restart()
        quick = world.newQuickReply()
        assertEquals(1, sims().size)
    }

    @Test
    fun aRedeliveryAfterTheClockJumpedIsNotSureThatNothingWent() {
        handedOverAndEnded()
        world.now += HOURS_MS

        deliver(call(isAgain = true))
        runBlocking { world.sender.recover() }

        assertEquals(1, sims().size)
        assertEquals(listOf(false), world.sureness)
        assertEquals(listOf(SendState.SENDING), world.states())
    }

    @Test
    fun aNewReplyTakesAwayTheOldNoteOfTheSameAlsoWhereItEndsBeforeItsOwn() {
        handedOverAndEnded()
        world.now += HOURS_MS
        quick = world.newQuickReply(endingAtTheDate())
        runCatching { deliver() }

        again()

        // Its own, not the one handed over before.
        assertEquals(2, theirRows().size)
        assertEquals(listOf(true), world.sureness)
    }

    @Test
    fun aRedeliveryOfANoteWithoutAnIdIsNotSureEither() {
        oneSim()
        quick =
            world.newQuickReply(
                object : ReplySends by world.sender.replies {
                    override suspend fun send(
                        reply: Reply,
                        stamp: ReplyStamp,
                    ): ReplyOutcome = throw Killed()
                },
            )
        runCatching { deliver() }
        val notes = world.folderRoot.resolve("quick_replies")
        notes.writeText(notes.readLines().joinToString("") { it.substringBeforeLast(' ') + "\n" })

        again()
        runBlocking { world.sender.recover() }

        assertEquals(emptyList<Int>(), sims())
        assertEquals(listOf(false), world.sureness)
        assertEquals(listOf(SendState.UNKNOWN), world.states())
    }
}
