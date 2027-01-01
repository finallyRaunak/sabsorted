package com.itoolverse.sabsorted.messaging.send

import android.app.Activity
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

    private fun call(
        isAgain: Boolean = false,
        text: String = TEXT,
    ) = replyCall(
        OutsideIntent(RESPOND_VIA_MESSAGE, "smsto:$CALLER", mapOf(TEXT_EXTRA to text)::get) { null },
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
        assertEquals(listOf(false), world.sureness)
    }

    // The reply went, and the process ended before its note was taken away.
    private fun sentWithItsNoteLeft() {
        oneSim()
        runCatching { runBlocking { quick.handle(call()) { world.dieAt = world.points + 1 } } }
        world.restart()
        quick = world.newQuickReply()
        world.answer(0, Activity.RESULT_OK)
    }

    // The same words to the same caller, chosen later: that process ends at once, and this request comes again.
    private fun saidAgainAfter(ms: Long) {
        sentWithItsNoteLeft()
        world.now += ms

        again()

        assertEquals(1, sims().size)
        assertEquals(listOf(SendState.SENT), world.states())
        assertEquals(listOf(Told.UNSENT), world.told)
        assertEquals(listOf(false), world.sureness)
    }

    @Test
    fun aNoteOfASentReplyDoesNotSilenceOneGivenHoursLater() = saidAgainAfter(HOURS_MS)

    @Test
    fun norOneGivenDaysLater() = saidAgainAfter(36 * HOURS_MS)

    @Test
    fun aSentReplyGivenAgainWithinTheHourIsNotToldOfAgain() {
        sentWithItsNoteLeft()

        again()

        assertEquals(1, sims().size)
        assertEquals(emptyList<Told>(), world.told)
    }

    // Another reply, after the clock jumped, sweeps the note of the first away.
    @Test
    fun aRequestWhoseNoteWasSweptIsNotSureThatNothingWent() {
        handedOverAndEnded()
        world.now += HOURS_MS
        runBlocking { quick.handle(call(text = "made-up other")) {} }

        again()

        assertEquals(2, sims().size)
        assertEquals(listOf(false), world.sureness)
        assertEquals(listOf(SendState.SENDING, SendState.SENDING, SendState.UNKNOWN), world.states().sorted())
    }

    @Test
    fun norIsOneWhoseNoteCouldNotBeWritten() {
        oneSim()
        world.failsFiles = true
        world.atSend = { world.dieAt = world.points + 2 }
        runCatching { deliver() }
        world.atSend = {}
        world.failsFiles = false

        again()

        assertEquals(1, sims().size)
        assertEquals(listOf(false), world.sureness)
        assertEquals(listOf(SendState.SENDING, SendState.UNKNOWN), world.states().sorted())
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
