package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RESPOND_VIA_MESSAGE = "android.intent.action.RESPOND_VIA_MESSAGE"
private const val CALLER = "+910000000001"
private const val INDEX_EXTRA = "android.telephony.extra.SUBSCRIPTION_INDEX"
private const val TEXT_EXTRA = "android.intent.extra.TEXT"

class QuickReplyTest {
    private val world = SendWorld()
    private var quick = world.newQuickReply()
    private var ends = 0

    @After
    fun close() = world.close()

    private fun call(
        link: String? = "smsto:$CALLER",
        isAgain: Boolean = false,
        vararg extras: Pair<String, Any?> = arrayOf(TEXT_EXTRA to TEXT),
    ) = replyCall(OutsideIntent(RESPOND_VIA_MESSAGE, link, mapOf(*extras)::get) { null }, isAgain)

    private fun deliver(call: ReplyCall = call()) = runBlocking { quick.handle(call) { ends++ } }

    private fun named(subId: Any?) = call(extras = arrayOf(TEXT_EXTRA to TEXT, INDEX_EXTRA to subId))

    private fun oneSim() = world.radio.takeOut(2)

    // As a process that ends and is given the same request again.
    private fun again(call: ReplyCall = call(isAgain = true)) {
        world.restart()
        quick = world.newQuickReply()
        deliver(call)
    }

    private fun sims() = world.radio.handOvers.map { it.subId }

    private fun assertKept() {
        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(listOf(MessageBox.FAILED), world.boxes())
        assertEquals(emptyList<Int>(), sims())
    }

    @Test
    fun oneSimIsUsed() {
        oneSim()

        deliver()

        assertEquals(listOf(1), sims())
        assertEquals(
            CALLER,
            world.radio.handOvers
                .single()
                .address,
        )
        assertEquals(emptyList<Told>(), world.told)
        assertEquals(1, ends)
    }

    @Test
    fun twoSimsSendOnTheOneTheCallNames() {
        deliver(named(2))

        assertEquals(listOf(2), sims())
        assertEquals(emptyList<Told>(), world.told)
    }

    @Test
    fun theOlderNameOfTheSimExtraIsReadToo() {
        deliver(call(extras = arrayOf(TEXT_EXTRA to TEXT, "subscription" to 2)))

        assertEquals(listOf(2), sims())
    }

    @Test
    fun twoSimsAndNoneNamedKeepTheTextAndAsk() {
        world.newChatSim = com.itoolverse.sabsorted.data.settings.NewChatSim.SIM_1

        deliver()

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
        assertEquals(1, ends)
    }

    @Test
    fun aNamedSimThatIsNotThereOrTwoNamesDoNotChoose() {
        listOf(named(9), named("2")).forEach { deliver(it).also { world.radio.elapsed += 60_000 } }
        deliver(call(extras = arrayOf(TEXT_EXTRA to TEXT, INDEX_EXTRA to 1, "subscription" to 2)))

        assertEquals(emptyList<Int>(), sims())
        assertEquals(List(3) { Told.CHOOSE_SIM }, world.told)
    }

    @Test
    fun simsThatAreNotKnownKeepTheTextAndAsk() {
        world.radio.simsUnknown = true

        deliver(named(1))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    @Test
    fun aPhoneWithNoSimSaysNotSent() {
        world.radio.active.clear()

        deliver()

        assertKept()
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun theDraftOfTheChatIsLeftAsItIs() {
        world.draft("half typed")
        oneSim()

        deliver()

        assertEquals("half typed", world.draftText())
        assertEquals(1, sims().size)
    }

    @Test
    fun withoutTheRoleNothingIsSentAndTheTextIsKept() {
        oneSim()
        world.store.hasAccess = false

        deliver()

        assertEquals(emptyList<Int>(), sims())
        assertEquals(TEXT, world.draftText())
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun aTextThatNothingCanHoldIsToldAsLost() {
        oneSim()
        world.databasesThere.userThere = false
        world.store.hasAccess = false

        deliver()

        assertEquals(listOf(Told.LOST), world.told)
        assertEquals(1, ends)
    }

    @Test
    fun aHandOverThatFailsIsTold() {
        oneSim()
        world.store.refused += StoreCall.SET_BOX

        deliver()

        assertKept()
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun aSecondStartOfOneChoiceSendsNothing() {
        oneSim()

        deliver()
        world.radio.elapsed += 1_000
        deliver()

        assertEquals(1, sims().size)
        assertEquals(2, ends)
    }

    @Test
    fun theSameTextChosenAgainLaterIsSentAgain() {
        oneSim()

        deliver()
        world.radio.elapsed += 60_000
        deliver()

        assertEquals(2, sims().size)
    }

    @Test
    fun aRequestGivenAgainIsNeverSent() {
        oneSim()

        again()

        assertKept()
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun endingBeforeAnythingWasSavedKeepsTheTextAndTells() {
        oneSim()
        // The first place is the write of the note of this delivery.
        world.dieAt = world.points + 1
        runCatching { deliver() }

        again()

        assertKept()
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun endingAfterTheHandOverMakesNoSecondRowAndNoSecondSend() {
        oneSim()
        var isDead = false
        world.atSend = {
            isDead = true
            world.dieAt = world.points + 3
        }
        runCatching { deliver() }
        assertTrue(isDead)
        world.atSend = {}

        again()

        assertEquals(1, sims().size)
        assertEquals(1, world.store.rows.size)
        assertEquals(1, world.sends().size)
    }

    @Test
    fun severalRecipientsAreEachSentTo() {
        oneSim()

        deliver(call("smsto:$CALLER,+910000000002"))

        assertEquals(2, sims().size)
        assertEquals(emptyList<Told>(), world.told)
    }

    @Test
    fun anEmptyTextDoesNothingAndEnds() {
        deliver(call(extras = arrayOf(TEXT_EXTRA to "  ")))
        deliver(call(extras = arrayOf()))

        assertTrue(world.sends().isEmpty())
        assertEquals(emptyList<Told>(), world.told)
        assertEquals(2, ends)
    }

    @Test
    fun aRequestWithNoNumberIsToldAsLost() {
        listOf(null, "smsto:", "tel:$CALLER", "smsto:asha@example.com").forEach { deliver(call(it)) }

        assertTrue(world.sends().isEmpty())
        assertEquals(List(4) { Told.LOST }, world.told)
        assertEquals(4, ends)
    }

    @Test
    fun aTextTooLongToReadWholeIsNotSentCutShort() {
        oneSim()

        deliver(call(extras = arrayOf(TEXT_EXTRA to "a".repeat(MOST_TEXT + 1))))

        assertEquals(emptyList<Int>(), sims())
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun anUnexpectedFailureKeepsTheTextTellsAndEnds() {
        oneSim()
        world.atParts = { error("made-up") }

        deliver()

        assertEquals(emptyList<Int>(), sims())
        assertFalse(world.told.isEmpty())
        assertNull(world.draftText())
        assertEquals(1, ends)
    }

    @Test
    fun theAlertsAreThoseOfTheContractAndALostTextHasItsOwn() {
        val alerts = FakeMessageAlerts()
        val lost = mutableListOf<String?>()
        val notices = AlertReplyNotices(alerts) { lost += it }

        notices.chooseSim(CALLER)
        notices.unsent(CALLER, 7)
        notices.unsent(CALLER, null)
        notices.lost(CALLER)

        val kinds = listOf(ProblemKind.CHOOSE_SIM, ProblemKind.UNSENT, ProblemKind.UNSENT)
        assertEquals(kinds, alerts.problems.map { it.kind })
        assertEquals(7, alerts.problems[1].id)
        assertEquals(listOf<String?>(CALLER), lost)
    }

    @Test
    fun aFailureBeforeAnythingIsSavedIsToldAsLostAndEnds() {
        val broken =
            object : ReplySends {
                override suspend fun date(): Long = error("made-up")

                override suspend fun send(
                    reply: Reply,
                    dateMs: Long,
                ) = error("unused")

                override suspend fun settle(
                    reply: Reply,
                    dateMs: Long,
                ) = error("unused")
            }
        quick = world.newQuickReply(broken)

        deliver()

        assertEquals(listOf(Told.LOST), world.told)
        assertEquals(1, ends)
    }

    @Test
    fun nothingIsSaidOfTheContent() {
        assertFalse(TEXT in call().toString() || CALLER in call().toString())
    }

    @Test
    fun theNotesHoldNoTextAndNoNumber() {
        oneSim()
        world.atSend = { assertFalse(CALLER in world.filesText() || TEXT in world.filesText()) }

        deliver()

        assertEquals(1, sims().size)
    }
}
