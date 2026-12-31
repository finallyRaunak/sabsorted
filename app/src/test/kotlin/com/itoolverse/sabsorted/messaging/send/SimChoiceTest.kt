package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.settings.NewChatSim
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimChoiceTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    private fun answer() = runBlocking { world.sender.simFor(CHAT) }

    private fun choose(subId: Int) = runBlocking { world.sender.sims.remember(CHAT, subId) }

    private fun answerFor(setting: NewChatSim): SimAnswer {
        world.newChatSim = setting
        return answer()
    }

    @Test
    fun aNewChatGoesByTheSetting() {
        world.radio.defaultSim = 2

        assertEquals(SimAnswer.Use(2), answerFor(NewChatSim.PHONE_DEFAULT))
        assertEquals(SimAnswer.Use(1), answerFor(NewChatSim.SIM_1))
        assertEquals(SimAnswer.Use(2), answerFor(NewChatSim.SIM_2))
        assertEquals(SimAnswer.Ask, answerFor(NewChatSim.ASK))
        world.radio.defaultSim = null
        assertEquals(SimAnswer.Ask, answerFor(NewChatSim.PHONE_DEFAULT))
    }

    @Test
    fun withOneSimThereIsNothingToAsk() {
        world.radio.takeOut(1)
        world.radio.defaultSim = null

        assertEquals(SimAnswer.Use(2), answerFor(NewChatSim.PHONE_DEFAULT))
        assertEquals(SimAnswer.Use(2), answerFor(NewChatSim.ASK))
    }

    @Test
    fun aSimNamedInTheSettingThatIsNotThereIsGone() {
        world.radio.takeOut(2)

        assertEquals(SimAnswer.Gone, answerFor(NewChatSim.SIM_2))
    }

    @Test
    fun aChatKeepsTheSimChosenInIt() {
        assertTrue(choose(2))
        world.restart()

        assertEquals(SimAnswer.Use(2), answerFor(NewChatSim.SIM_1))
    }

    @Test
    fun aRemovedSimIsGoneAlsoWhenOnlyOneIsLeft() {
        choose(2)
        world.radio.takeOut(2)

        assertEquals(SimAnswer.Gone, answer())
        assertFalse(choose(2))
        assertEquals(SimAnswer.Gone, answer())
    }

    @Test
    fun anIdFoundInAnotherSlotIsNotTakenForTheChosenSim() {
        choose(2)
        world.radio.takeOut(1)
        world.radio.takeOut(2)
        world.radio.active += Sim(2, 0, "another card")

        assertEquals(SimAnswer.Gone, answer())
    }

    @Test
    fun whileTheSimsAreNotKnownTheAnswerIsNeverGone() {
        choose(2)
        world.radio.simsUnknown = true

        assertEquals(SimAnswer.Ask, answer())
    }

    @Test
    fun whileTheChoiceOrTheSettingCannotBeReadNothingIsGuessed() {
        world.choicesFail = true
        assertEquals(SimAnswer.Ask, answer())
        world.choicesFail = false
        choose(2)
        world.failNextDatabaseCall()

        assertEquals(SimAnswer.Ask, answer())
    }

    @Test
    fun theSimOfASendFromTheBoxStaysWithTheChat() {
        world.draft()
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 2) }

        assertEquals(SimAnswer.Use(2), answer())
    }

    @Test
    fun aSimNamedForAnotherTryStaysWithTheChat() {
        world.store.refused += StoreCall.SET_BOX
        world.draft()
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }
        world.store.refused.clear()

        val send = world.sends().single()
        assertTrue(runBlocking { world.sender.retry(send.id, 2, send.attempt) })

        assertEquals(SimAnswer.Use(2), answer())
    }
}
