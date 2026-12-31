package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.posting
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SimAnswer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** From the alert as it is built to the answer typed into it, through what the intent of its button carries. */
class BuiltAlertReplyTest {
    private val rig = ReplyRig().apply { add() }
    private val radio = rig.world.radio

    @After
    fun close() = rig.close()

    /** What the intent of the alert's Reply button carries. With two SIMs in the phone, [chosen] is the one asked for. */
    private fun built(chosen: Int = 1): Map<String, Any> {
        val waits = mutableListOf<() -> Unit>()
        val replySims =
            AskedReplySims(
                sims = radio::sims,
                ask = { _, answer -> answer(SimAnswer.Use(chosen)) },
                slotOf = { it },
                isShowing = { true },
                update = {},
                later = { _, work -> waits += work },
            )
        val alert = made(AlertKey.Row(MessageRef(MessageKind.SMS, 1), CAME_MS), ASKED_BY, chatKey = ASKED_BY)
        replySims.of(alert)
        waits.toList().forEach { it() }
        val facts = AlertFacts(AlertPrivacy(), replySims.of(alert), isReduced = false, isLocked = false)
        val tap = AlertButtons.of(alert.posting(), facts).single { it.kind == TapKind.REPLY }
        return tap.extras()
    }

    private fun answer(extras: Map<String, Any>) {
        rig.reply(alertWant(TapKind.REPLY.name, extras::get) { ANSWERED }!!)
    }

    private fun builtWithOne(): Map<String, Any> {
        radio.takeOut(2)
        val extras = built()
        radio.active += Sim(2, 1, "made up")
        return extras
    }

    private fun sentOn() = radio.handOvers.map { it.subId }

    private fun assertKept() {
        assertEquals(emptyList<Int>(), sentOn())
        assertEquals(listOf(Said.CHOOSE_SIM), rig.said)
        assertEquals(true, rig.isKept())
    }

    @Test
    fun builtWithOneSimDoesNotOutweighTheChoiceOfTheChat() {
        val extras = builtWithOne()
        runBlocking {
            rig.world.sender.sims
                .remember(ASKED_BY, 2)
        }

        answer(extras)

        assertKept()
    }

    @Test
    fun builtWithOneSimDoesNotOutweighTheSimForNewChats() {
        val extras = builtWithOne()
        radio.defaultSim = 2

        answer(extras)

        assertKept()
    }

    @Test
    fun builtWithOneSimSendsThereWhereTheChatWouldUseIt() {
        val extras = builtWithOne()

        answer(extras)

        assertEquals(listOf(1), sentOn())
    }

    @Test
    fun theSimTheButtonNamedStandsAgainstTheChoiceOfTheChat() {
        runBlocking {
            rig.world.sender.sims
                .remember(ASKED_BY, 1)
        }

        answer(built(chosen = 2))

        assertEquals(listOf(2), sentOn())
    }
}
