package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.alert.AlertKey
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
    ) = replyCall(OutsideIntent(RESPOND_VIA_MESSAGE, link, mapOf(*extras)::get) { null }, isAgain, world.radio.elapsed)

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
    fun afterErrorsThatRepeatNothingIsSentAndTheTextIsKept() {
        oneSim()
        quick = world.newQuickReply(isReduced = { true })

        deliver()

        assertKept()
        assertEquals(listOf(Told.UNSENT), world.told)
        assertEquals(1, ends)
    }

    @Test
    fun whereTheReducedStateCannotBeToldNothingIsSent() {
        quick = world.newQuickReply(isReduced = { error("no answer") })

        deliver(named(2))

        assertKept()
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    // The only SIM left is not the one asked for.
    @Test
    fun aNamedSimThatIsGoneIsNotReplacedByTheOnlyOneLeft() {
        oneSim()

        deliver(named(2))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    // Two names are a choice that cannot be told, not no choice.
    @Test
    fun twoDifferentNamesOnAPhoneWithOneSimAsk() {
        oneSim()

        deliver(call(extras = arrayOf(TEXT_EXTRA to TEXT, INDEX_EXTRA to 1, "subscription" to 2)))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    @Test
    fun theSameNameTwiceOrBesideNoneIsOneName() {
        listOf(2 to 2, 2 to -1, null to 2, 2 to 2L, 2L to -1L).forEach { (first, older) ->
            deliver(call(extras = arrayOf(TEXT_EXTRA to TEXT, INDEX_EXTRA to first, "subscription" to older)))
            world.radio.elapsed += 60_000
        }

        assertEquals(List(5) { 2 }, sims())
    }

    @Test
    fun aSimIdThatIsNoneIsNoName() {
        oneSim()

        listOf(-1, -1L, null).forEach {
            deliver(named(it))
            world.radio.elapsed += 60_000
        }

        assertEquals(listOf(1, 1, 1), sims())
    }

    @Test
    fun aLongNamesASimAsAnIntDoes() {
        deliver(named(2L))

        assertEquals(listOf(2), sims())
    }

    @Test
    fun aLongNameOfASimThatIsGoneIsNotReplacedByTheOnlyOneLeft() {
        oneSim()

        deliver(named(2L))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    // It names a SIM, and which one cannot be told: not the same as naming none.
    @Test
    fun aNameThatIsNoSimIdAsks() {
        oneSim()
        val names = listOf<Any>("2", 2.0, true, Int.MAX_VALUE + 1L, Long.MIN_VALUE)

        names.forEach {
            deliver(named(it))
            world.radio.elapsed += 60_000
        }

        assertEquals(emptyList<Int>(), sims())
        assertEquals(List(names.size) { SendState.FAILED }, world.states())
        assertEquals(List(names.size) { Told.CHOOSE_SIM }, world.told)
    }

    @Test
    fun aNameThatCannotBeReadAsks() {
        oneSim()
        val intent =
            OutsideIntent(RESPOND_VIA_MESSAGE, "smsto:$CALLER", { name ->
                if (name == INDEX_EXTRA) error("made-up unreadable parcel")
                TEXT.takeIf { name == TEXT_EXTRA }
            }) { null }

        deliver(replyCall(intent, isAgain = false, cameMs = 0))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    @Test
    fun anIntAndALongThatDifferAsk() {
        oneSim()

        deliver(call(extras = arrayOf(TEXT_EXTRA to TEXT, INDEX_EXTRA to 1L, "subscription" to 2)))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    @Test
    fun aUsableNameBesideOneThatIsNotAsks() {
        oneSim()

        deliver(call(extras = arrayOf(TEXT_EXTRA to TEXT, INDEX_EXTRA to 1, "subscription" to "1")))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    // The same words with no SIM named have just gone: this one is still kept and asked about.
    @Test
    fun anUnclearNameRightAfterASentReplyIsNotDroppedAsGivenTwice() {
        oneSim()
        deliver()

        deliver(named("2"))

        assertEquals(1, sims().size)
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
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
        quick =
            world.newQuickReply(
                object : ReplySends by world.sender.replies {
                    override suspend fun send(
                        reply: Reply,
                        dateMs: Long,
                    ): ReplyOutcome = error("made-up")
                },
            )

        deliver()

        assertEquals(listOf(Told.UNSENT), world.told)
        assertKept()
        assertNull(world.draftText())
        assertEquals(1, ends)
    }

    @Test
    fun aQuickReplyThatSurelyDidNotGoIsToldAsSure() {
        oneSim()
        quick =
            world.newQuickReply(
                object : ReplySends by world.sender.replies {
                    override suspend fun send(
                        reply: Reply,
                        dateMs: Long,
                    ): ReplyOutcome = error("made-up")
                },
            )

        deliver()

        assertEquals(listOf(true), world.sureness)
    }

    @Test
    fun theAlertsAreThoseOfTheContractAndALostTextHasItsOwn() {
        val alerts = FakeMessageAlerts()
        val lost = mutableListOf<String?>()
        val failed = world.newFailedSends(alerts)
        val notices = AlertReplyNotices(failed) { lost += it }
        world.draft(TEXT, CALLER)
        runBlocking { world.sender.fromBox(CALLER, listOf(CALLER), 1) }
        val id = world.sends().single().id

        runBlocking {
            notices.chooseSim(CALLER, null)
            notices.unsent(CALLER, id, isSure = true)
            notices.unsent(CALLER, null, isSure = false)
        }
        notices.lost(CALLER)

        val kinds = listOf(ProblemKind.CHOOSE_SIM, ProblemKind.UNSENT, ProblemKind.UNSENT)
        assertEquals(kinds, alerts.problems.map { it.kind })
        assertEquals(id, alerts.problems[1].id)
        assertEquals(listOf<String?>(CALLER), lost)
        assertEquals(listOf(false, true, false), alerts.problems.map(failed::isSendSure))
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

    // The request is answered and ended, and the process ends before the note of it is taken away.
    private fun deliverAndEndBeforeTheNoteGoes() {
        runCatching { runBlocking { quick.handle(call()) { world.dieAt = world.points + 1 } } }
        world.restart()
        quick = world.newQuickReply()
    }

    private fun theirRows() =
        world.store.rows.values
            .filter { it.body == TEXT }

    // Ends the process where the date of the message is asked for.
    private fun endingAtTheDate() =
        object : ReplySends by world.sender.replies {
            override suspend fun date(): Long = throw Killed()
        }

    @Test
    fun aSecondReplyAfterTwoSecondsIsSent() {
        oneSim()

        deliver()
        world.radio.elapsed += 2_000
        deliver()

        assertEquals(2, sims().size)
    }

    @Test
    fun theTimeBetweenTwoChoicesIsCountedFromWhenTheyCame() {
        oneSim()
        world.atSend = { world.radio.elapsed += 1_500 }

        deliver()
        world.radio.elapsed += 1_000
        deliver()

        assertEquals(2, sims().size)
    }

    @Test
    fun aChoiceMadeAgainAfterOneThatWasNotSentIsTaken() {
        oneSim()
        world.store.refused += StoreCall.SET_BOX
        deliver()
        world.store.refused.clear()

        deliver()

        assertEquals(1, sims().size)
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun aReplySentToSomeIsNotSentToThemAgain() {
        oneSim()
        var handOvers = 0
        world.store.beforeCall = {
            world.point()
            if (it == StoreCall.SET_BOX) {
                if (++handOvers == 2) world.store.refused += it else world.store.refused -= it
            }
        }
        val both = call("smsto:$CALLER,+910000000002")

        deliver(both)
        deliver(both)

        assertEquals(1, sims().size)
    }

    @Test
    fun theSameTextOnAnotherSimIsAnotherChoice() {
        deliver(named(1))
        deliver(named(2))

        assertEquals(listOf(1, 2), sims())
    }

    @Test
    fun anOldNoteGoesBeforeAnythingElse() {
        oneSim()
        deliverAndEndBeforeTheNoteGoes()
        quick = world.newQuickReply(endingAtTheDate())
        runCatching { deliver() }

        again()

        assertEquals(2, theirRows().size)
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun aRedeliveryFindsWhatWasSavedByTheDateOfItsNote() {
        oneSim()
        world.atSend = { world.dieAt = world.points + 3 }
        runCatching { deliver() }
        world.atSend = {}

        again()

        assertEquals(1, theirRows().size)
        assertEquals(1, world.sends().size)
        assertEquals(listOf(Told.UNSENT), world.told)
    }

    @Test
    fun twoDeathsLeaveOneNotSent() {
        oneSim()
        quick = world.newQuickReply(endingAtTheDate())
        runCatching { deliver() }
        world.restart()
        quick = world.newQuickReply()
        runCatching { runBlocking { quick.handle(call(isAgain = true)) { throw Killed() } } }

        again()

        assertEquals(1, theirRows().size)
        assertEquals(1, world.sends().size)
    }

    @Test
    fun aTextThatCannotBeReadIsToldAsLost() {
        deliver(call(extras = arrayOf(TEXT_EXTRA to 7)))
        deliver(
            replyCall(
                OutsideIntent(RESPOND_VIA_MESSAGE, "smsto:$CALLER", { error("made-up unreadable parcel") }) { null },
                isAgain = false,
                cameMs = 0,
            ),
        )

        assertEquals(listOf(Told.LOST, Told.LOST), world.told)
        assertTrue(world.sends().isEmpty())
        assertEquals(2, ends)
    }

    @Test
    fun aNumberInLocalFormIsKeyedForASimThatIsThere() {
        deliver()

        assertEquals(listOf<Int?>(1), world.keyedFor)
    }

    @Test
    fun severalNumbersInLocalFormAreNotFiledUnderTheFirstPersonsChat() {
        oneSim()
        world.isKeyOfASim = true

        deliver(call("smsto:$CALLER,+910000000002"))

        val own = "$CALLER,+910000000002"
        assertEquals(listOf(own, own), world.sends().map { it.chatKey })
    }

    // As the data layer leaves a message that was sent: the text is in Android's store alone.
    private fun clearBody() =
        runBlocking {
            val send = world.sends().single()
            world.dao.deleteSend(send.id)
            world.dao.insertSend(send.copy(body = null, state = SendState.SENT))
        }

    @Test
    fun aSentMessageWhoseBodyWasClearedIsStillFound() {
        oneSim()
        world.atSend = { world.dieAt = world.points + 3 }
        runCatching { deliver() }
        world.atSend = {}
        world.restart()
        clearBody()
        quick = world.newQuickReply()

        deliver(call(isAgain = true))

        assertEquals(1, world.sends().size)
        assertEquals(emptyList<Told>(), world.told)
    }

    @Test
    fun aSendForAnotherPersonOfTheSameDateIsNotTakenForIt() {
        oneSim()
        world.atSend = { world.dieAt = world.points + 3 }
        runCatching { deliver() }
        world.atSend = {}

        world.restart()
        val date = world.sends().first().messageDateMs
        val other = runBlocking { world.sender.replies.settle(Reply("x", listOf("+910000000003"), TEXT, 1), date) }

        assertEquals(Replied.KEPT, other.end)
        assertTrue(world.sends().any { it.recipient == "+910000000003" })
    }

    @Test
    fun aSendOfAnotherTextOfTheSameDateIsNotTakenForIt() {
        oneSim()
        world.atSend = { world.dieAt = world.points + 3 }
        runCatching { deliver() }
        world.atSend = {}

        world.restart()
        val date = world.sends().first().messageDateMs
        val other = runBlocking { world.sender.replies.settle(Reply("x", listOf(CALLER), "another text", 1), date) }

        assertEquals(Replied.KEPT, other.end)
        assertTrue(world.sends().any { it.body == "another text" })
    }

    // The first delivery had no database, so a row of Android's store holds the text; then the process ends.
    private fun keptWithoutADatabase() {
        world.databasesThere.userThere = false
        runCatching { runBlocking { quick.handle(call()) { throw Killed() } } }
    }

    @Test
    fun aSimThatChangedMakesNoSecondRowWithoutADatabase() {
        oneSim()
        keptWithoutADatabase()
        world.radio.active.clear()
        world.radio.active += Sim(2, 1, "SIM two")

        again()

        assertEquals(1, theirRows().size)
    }

    @Test
    fun aSimThatChangedMakesNoSecondRowWhenTheDatabaseIsBack() {
        keptWithoutADatabase()
        world.databasesThere.userThere = true
        oneSim()

        again()

        assertEquals(1, theirRows().size)
        assertEquals(1, world.sends().size)
        assertEquals(theirRows().size, world.sends().count { it.providerId != null })
    }

    @Test
    fun oneFailedReadMakesNoSecondRow() {
        oneSim()
        world.atSend = { world.dieAt = world.points + 3 }
        runCatching { deliver() }
        world.atSend = {}
        world.restart()
        quick = world.newQuickReply()
        world.failNextDatabaseCall()

        deliver(call(isAgain = true))

        assertEquals(1, theirRows().size)
        assertEquals(1, world.sends().size)
    }

    @Test
    fun aTextGivenBackToTheDraftIsNotKeptASecondTime() {
        oneSim()
        world.store.refused += StoreCall.INSERT
        runCatching { runBlocking { quick.handle(call()) { throw Killed() } } }
        world.restart()
        world.store.refused.clear()
        runBlocking { world.sender.recover() }

        again()

        assertEquals(TEXT, world.draftText())
        assertTrue(theirRows().isEmpty())
        assertTrue(world.sends().isEmpty())
    }

    @Test
    fun aRedeliveryThatNothingCanHoldIsToldAsLost() {
        world.databasesThere.userThere = false
        world.store.hasAccess = false

        again()

        assertEquals(listOf(Told.LOST), world.told)
    }

    // Saved, with its undo state, and the process ends before the row of Android's store is written.
    private fun savedWithoutItsRow() {
        oneSim()
        world.store.beforeCall = {
            world.point()
            if (it == StoreCall.INSERT) {
                world.dieAt = world.points
                throw Killed()
            }
        }
        runCatching { deliver() }
        world.store.beforeCall = { world.point() }
    }

    @Test
    fun aRedeliveryWritesTheRowOfASendThatHasNoneAndFailsIt() {
        savedWithoutItsRow()

        again()

        assertKept()
    }

    @Test
    fun someThatAreNoNumbersAreToldBesideTheOnesSentTo() {
        oneSim()

        deliver(call("smsto:$CALLER,asha@example.com"))

        assertEquals(1, sims().size)
        assertEquals(listOf(Told.UNSENT), world.told)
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
