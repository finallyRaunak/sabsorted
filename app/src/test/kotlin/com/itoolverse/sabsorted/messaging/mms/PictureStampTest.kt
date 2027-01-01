package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.PICTURE_FAILED
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.Reply
import com.itoolverse.sabsorted.messaging.send.SendWorld
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val ONE_MINUTE = 60_000L
private const val NO_DATA = PICTURE_FAILED - 11
private const val SMS_REFUSED = 7

/** The time awake at the hand-over and the time of the answer, as user.db keeps them. */
class PictureStampTest {
    private val phone = PictureWorld()
    private val radio get() = phone.world.radio

    private fun handOver(
        chat: String = GROUP,
        subId: Int = 1,
    ) {
        phone.draft("made up words", chat = chat)
        phone.attach(chat = chat)
        phone.send(chat = chat, subId = subId)
        radio.elapsed += 1_000
    }

    private fun send() = phone.sends().single()

    @Test
    fun theTimeAwakeHasItsColumnAndThePartHoldsNoneOfIt() =
        phone.use {
            radio.elapsed = 10 * ONE_MINUTE
            radio.slept = 4 * ONE_MINUTE
            handOver()

            assertEquals(6 * ONE_MINUTE, send().handedUptime)
            assertNull(runBlocking { phone.world.dao.parts(send().id) }.single().sentError)
        }

    @Test
    fun theFirstAnswerIsStampedAndNoLaterOne() =
        phone.use {
            handOver()
            assertNull(send().answeredElapsed)

            radio.elapsed = 5 * ONE_MINUTE
            phone.answer(0, NO_DATA)
            radio.elapsed = 9 * ONE_MINUTE
            phone.answer(0, RESULT_ACCEPTED)

            assertEquals(5 * ONE_MINUTE, send().answeredElapsed)
        }

    @Test
    fun aRetryClearsBoth() =
        phone.use {
            handOver()
            phone.answer(0, NO_DATA)
            radio.elapsed = 7 * ONE_MINUTE
            radio.slept = ONE_MINUTE

            runBlocking { phone.sender.retry(send().id, null, 1) }

            assertNull(send().answeredElapsed)
            assertEquals(6 * ONE_MINUTE, send().handedUptime)
        }

    @Test
    fun anAnswerAfterAnotherStartOfThePhoneHasNoTime() =
        phone.use {
            handOver()
            radio.boot++

            phone.answer(0, RESULT_ACCEPTED)

            assertNull(send().answeredElapsed)
        }

    @Test
    fun aNewProcessKnowsWhenTheFirstWasAnswered() =
        phone.use {
            phone.own = mapOf(1 to ME, 2 to ME)
            handOver("made-up first")
            handOver("made-up second", subId = 2)
            radio.elapsed = 30 * ONE_MINUTE
            phone.answer(0, RESULT_ACCEPTED)
            phone.restart()

            fun second() = phone.sends().single { it.chatKey == "made-up second" }.state

            phone.world.waitRunsOut(30 * ONE_MINUTE)
            assertEquals(SendState.SENDING, second())
            phone.world.waitRunsOut(6 * ONE_MINUTE)
            assertEquals(SendState.UNKNOWN, second())
        }

    @Test
    fun anSmsHasNeither() =
        SendWorld().use { world ->
            fun stamps() = world.sends().map { it.handedUptime to it.answeredElapsed }

            runBlocking { world.sender.reply(Reply("made-up", listOf(ASHA), "made up words", 1)) }
            assertEquals(listOf(null to null), stamps())
            world.answer(0, SMS_REFUSED)
            assertEquals(listOf(null to null), stamps())
            runBlocking { world.sends().single().let { world.sender.retry(it.id, null, it.attempt) } }
            world.answer(1, RESULT_ACCEPTED)

            assertEquals(listOf(null to null), stamps())
            assertEquals(listOf(SendState.SENT), world.states())
        }
}
