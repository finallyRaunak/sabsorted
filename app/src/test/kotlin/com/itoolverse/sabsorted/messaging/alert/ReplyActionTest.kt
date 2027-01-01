package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import com.itoolverse.sabsorted.messaging.send.Reply
import com.itoolverse.sabsorted.messaging.send.ReplyOutcome
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.ReplyStamp
import com.itoolverse.sabsorted.messaging.send.Sim
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val TAG = "SMS:1:$CAME_MS"

class ReplyActionTest {
    private val rig = ReplyRig()

    @After
    fun close() = rig.close()

    private fun sims() =
        rig.world.radio.handOvers
            .map { it.subId }

    private fun assertDone() {
        assertTrue(rig.isRead())
        assertEquals(listOf(TAG), rig.dismissed)
        assertEquals(listOf(TAG), rig.refreshed)
    }

    private fun assertNotSent(vararg told: Said) {
        assertEquals(emptyList<Int>(), sims())
        assertEquals(told.toList(), rig.said)
        assertTrue(rig.isKept())
    }

    @Test
    fun theAnswerGoesToTheSenderOnTheSimOfTheButtonAndTheDraftStays() {
        rig.add()
        rig.world.draft("made-up draft", ASKED_BY)

        rig.reply(rig.want(subId = 2, isSimShown = true))

        assertEquals(listOf(ASKED_BY), rig.addresses())
        assertEquals(listOf(2), sims())
        assertEquals("made-up draft", rig.world.draftText(ASKED_BY))
        assertEquals(emptyList<Said>(), rig.said)
        assertDone()
    }

    @Test
    fun anAlertThatNamesNoSimSendsNothingEvenWithOne() {
        rig.add()
        rig.world.radio.takeOut(2)

        rig.reply(rig.want(subId = null))

        assertNotSent(Said.CHOOSE_SIM)
    }

    @Test
    fun aSimThatIsGoneSendsNothingAndAsksForOne() {
        rig.add()
        rig.world.radio.takeOut(2)

        rig.reply(rig.want(subId = 2))

        assertNotSent(Said.CHOOSE_SIM)
        assertDone()
    }

    @Test
    fun twoSimsAndNoneNamedSendsNothing() {
        rig.add()

        rig.reply(rig.want(subId = null))

        assertNotSent(Said.CHOOSE_SIM)
    }

    // An alert built with one SIM names it: that is not a choice against the one of the chat.
    @Test
    fun theSimOfAnAlertBuiltWithOneDoesNotOutweighTheOneChosenForTheChat() {
        rig.add()
        runBlocking {
            rig.world.sender.sims
                .remember(ASKED_BY, 2)
        }
        rig.world.radio.takeOut(2)

        rig.reply(rig.want(subId = 1))

        assertNotSent(Said.CHOOSE_SIM)
    }

    @Test
    fun aCardChangedSinceTheAlertWasBuiltSendsNothing() {
        rig.add()
        rig.world.radio.takeOut(2)
        rig.world.radio.takeOut(1)
        rig.world.radio.active += Sim(3, 0, "made up")

        rig.reply(rig.want(subId = 1))

        assertNotSent(Said.CHOOSE_SIM)
    }

    @Test
    fun theOnlySimIsNotUsedInPlaceOfTheOneChosenForTheChat() {
        rig.add()
        runBlocking {
            rig.world.sender.sims
                .remember(ASKED_BY, 2)
        }
        rig.world.radio.takeOut(2)

        rig.reply(rig.want(subId = null))

        assertNotSent(Said.CHOOSE_SIM)
    }

    @Test
    fun twoTapsSendOnce() {
        rig.add()

        rig.reply()
        rig.reply()

        assertEquals(listOf(ASKED_BY), rig.addresses())
        assertEquals(emptyList<Said>(), rig.said)
    }

    @Test
    fun theSameIntentInANewProcessSendsNothingMore() {
        rig.add()
        rig.reply()
        rig.restart()

        rig.reply()

        assertEquals(listOf(ASKED_BY), rig.addresses())
        assertEquals(emptyList<Said>(), rig.said)
    }

    @Test
    fun anotherTextFromTheSameAlertIsAnotherAnswer() {
        rig.add()

        rig.reply()
        rig.reply(rig.want("made-up second"))

        assertEquals(2, rig.addresses().size)
    }

    @Test
    fun anEmptyAnswerSendsNothingAndTheAlertStays() {
        rig.add()

        listOf(null, "", "  \n").forEach { rig.reply(rig.want(it)) }

        assertEquals(emptyList<Int>(), sims())
        assertEquals(emptyList<Said>(), rig.said)
        assertEquals(emptyList<String>(), rig.dismissed)
        assertEquals(3, rig.refreshed.size)
        assertFalse(rig.isRead())
    }

    @Test
    fun anIdUsedAgainIsNotAnswered() {
        rig.add(date = 5_000)

        rig.reply()

        assertEquals(emptyList<Int>(), sims())
        assertEquals(listOf(Said.LOST), rig.said)
        assertFalse(rig.isRead())
    }

    @Test
    fun aMessageDeletedAfterItsAnswerWentIsNotToldAsLost() {
        val ref = rig.add()
        rig.reply()
        rig.incoming.remove(ref)
        rig.restart()

        rig.reply()

        assertEquals(emptyList<Said>(), rig.said)
    }

    @Test
    fun aSenderThatCannotBeAnsweredIsNotAnswered() {
        rig.add(sender = "VM-BANKSB")

        rig.reply()

        assertEquals(emptyList<Int>(), sims())
        assertEquals(listOf(Said.LOST), rig.said)
    }

    @Test
    fun aGroupIsNotAnsweredWithSeparateSmsButKeptAsItsDraft() {
        rig.addGroup()

        rig.reply(rig.want(tag = "MMS:1:$CAME_MS"))

        assertNotSent(Said.UNSENT)
        assertEquals(ANSWERED, rig.world.draftText("+910000000001,+910000000002,+910000000003"))
        assertTrue(rig.isRead(kind = MessageKind.MMS))
    }

    @Test
    fun underAppLockAndInTheReducedStateTheAnswerIsKeptAsADraft() {
        rig.add()
        rig.privacy = AlertPrivacy(appLock = true)
        rig.reply()
        assertNotSent(Said.UNSENT)
        assertEquals(ANSWERED, rig.world.draftText(ASKED_BY))

        rig.privacy = AlertPrivacy()
        rig.isReduced = true
        rig.reply(rig.want("made-up second"))

        assertEquals(emptyList<Int>(), sims())
        assertTrue(rig.isKept("made-up second"))
    }

    @Test
    fun aTextThatIsTooLongIsKeptAndNotSentInPart() {
        rig.add()
        val long = "a".repeat(20_001)

        rig.reply(rig.want(long))

        assertEquals(emptyList<Int>(), sims())
        assertEquals(listOf(Said.UNSENT), rig.said)
        assertTrue(rig.isKept("a".repeat(20_000)))
    }

    @Test
    fun withoutANoteNothingIsSent() {
        rig.add()
        rig.world.failsFiles = true

        rig.reply()

        assertNotSent(Said.UNSENT)
    }

    @Test
    fun aTextThatCannotBeKeptIsToldAndMayBeAnsweredAgain() {
        rig.add()
        rig.world.databasesThere.userThere = false
        rig.world.store.refused += StoreCall.INSERT

        rig.reply()

        assertEquals(listOf(Said.LOST), rig.said)
        assertFalse(rig.isRead())
        assertEquals(emptyList<String>(), rig.dismissed)
        assertEquals(listOf(TAG), rig.refreshed)

        rig.world.databasesThere.userThere = true
        rig.world.store.refused
            .clear()
        rig.reply()

        assertEquals(listOf(ASKED_BY), rig.addresses())
    }

    @Test
    fun withoutTheRoleTheAlertStaysAndStopsSpinning() {
        rig.add()
        rig.hasRole = false
        rig.world.store.hasAccess = false

        rig.reply()

        assertEquals(emptyList<Int>(), sims())
        assertEquals(emptyList<String>(), rig.dismissed)
        assertEquals(listOf(TAG), rig.refreshed)
    }

    private fun failingBeforeSaving(): (ReplySends) -> ReplySends =
        { real ->
            object : ReplySends by real {
                override suspend fun send(
                    reply: Reply,
                    stamp: ReplyStamp,
                ): ReplyOutcome = error("made-up")
            }
        }

    @Test
    fun aFailureNobodyExpectedKeepsTheTextAndTells() {
        rig.add()
        rig.replies = failingBeforeSaving()
        rig.renew()

        rig.reply()

        assertNotSent(Said.UNSENT)
        assertTrue(rig.world.states().all { it == SendState.FAILED })
    }

    // The process ends before anything of the answer is saved, and the broadcast is not given again.
    @Test
    fun aReplyThatAnEndedProcessNeverSavedIsToldAtTheNextStart() {
        rig.add()
        rig.world.diesAtFileWrite = 2
        runCatching { rig.reply() }
        rig.restart()

        rig.recover()
        rig.recover()

        assertEquals(emptyList<Int>(), sims())
        assertEquals(listOf(Said.UNSENT), rig.said)
        assertTrue(rig.isKept())
    }

    @Test
    fun aStartDoesNotTellOfAReplyThatWentOrThatThisProcessTook() {
        rig.add()
        rig.reply()
        rig.recover()
        rig.restart()
        rig.recover()

        assertEquals(emptyList<Said>(), rig.said)
    }

    // A broadcast is not given again: the text is on disk before anything is waited for.
    @Test
    fun aProcessThatEndsWhileTheSendLockIsHeldKeepsTheAnswerAtTheNextStart() {
        rig.add()
        runBlocking {
            rig.world.lock.lock()
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(rig.want()) }
            waiting.cancel()
            rig.world.lock.unlock()
        }
        rig.restart()

        rig.recover()
        rig.recover()

        assertEquals(emptyList<Int>(), sims())
        assertEquals(listOf(Said.UNSENT), rig.said)
        assertTrue(rig.isKept())
    }

    @Test
    fun theSameTextTypedAgainAfterItWasKeptIsSent() {
        rig.add()
        rig.world.radio.takeOut(2)
        rig.reply(rig.want(subId = 2))

        rig.reply(rig.want(subId = 1))

        assertEquals(listOf(1), sims())
    }

    @Test
    fun aStoreThatCannotBeReadKeepsTheTextAsTheDraftOfTheChat() {
        rig.add()
        rig.incoming.ready = false

        rig.reply()

        assertNotSent(Said.UNSENT)
        assertEquals(ANSWERED, rig.world.draftText(ASKED_BY))
    }

    @Test
    fun aSentAnswerIsNotToldAsLostWhileTheDatabaseCannotBeRead() {
        rig.add()
        rig.world.atSend = { rig.world.dieAt = rig.world.points + 1 }
        runCatching { rig.reply() }
        rig.world.atSend = {}
        rig.restart()
        rig.world.databasesThere.userThere = false

        rig.recover()
        rig.world.databasesThere.userThere = true
        rig.restart()
        rig.recover()

        assertEquals(1, sims().size)
        assertFalse(Said.LOST in rig.said)
    }

    @Test
    fun whatSurelyDidNotGoIsToldAsSure() {
        rig.add()
        rig.world.radio.takeOut(2)
        rig.reply(rig.want(subId = 2))
        rig.privacy = AlertPrivacy(appLock = true)
        rig.reply(rig.want("made-up second"))
        rig.addGroup(9)
        rig.privacy = AlertPrivacy()
        rig.reply(rig.want("made-up third", tag = "MMS:9:$CAME_MS"))

        assertEquals(listOf(true, true), rig.sureness)
        assertEquals(listOf(Said.CHOOSE_SIM, Said.UNSENT, Said.UNSENT), rig.said)
    }

    // The process ends once Android has the message; no result comes.
    @Test
    fun whatMayHaveGoneIsNotToldAsSure() {
        rig.add()
        rig.world.atSend = { rig.world.dieAt = rig.world.points + 1 }
        runCatching { rig.reply() }
        rig.world.atSend = {}
        rig.restart()
        rig.world.waitRunsOut()

        rig.recover()

        assertEquals(listOf(false), rig.sureness)
    }

    @Test
    fun aNoticeThatCouldNotBePostedIsToldAtTheNextStart() {
        rig.add()
        rig.world.radio.takeOut(2)
        rig.failsNotices = true
        rig.reply(rig.want(subId = 2))
        rig.failsNotices = false
        rig.restart()

        rig.recover()
        rig.recover()

        assertEquals(listOf(Said.UNSENT), rig.said)
        assertEquals(listOf(true), rig.sureness)
    }

    @Test
    fun recoverLeavesAloneAReplyThatThisProcessHasTaken() {
        rig.add()
        rig.add(id = 2)
        runBlocking {
            rig.world.lock.lock()
            launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(rig.want()) }
            launch(start = CoroutineStart.UNDISPATCHED) { rig.action.recover() }
            val second = rig.want("made-up second", tag = "SMS:2:$CAME_MS")
            launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(second) }
            rig.world.lock.unlock()
        }

        assertEquals(2, sims().size)
        assertEquals(emptyList<Said>(), rig.said)
    }

    @Test
    fun aStoreThatCannotBeReadAndNoChatNamedIsToldAsLost() {
        rig.add()
        rig.incoming.ready = false

        rig.reply(rig.want(chat = null))

        assertEquals(listOf(Said.LOST), rig.said)
    }
}

class ReplyDeathTest {
    // Wherever the process ends, the reply goes at most once, and what did not go is told at the next start.
    @Test
    fun aDeathAnywhereLeavesTheReplySentOrTold() {
        var point = 0
        var isThrough = false
        var noted = 0
        while (!isThrough) {
            ReplyRig().use { rig ->
                rig.add()
                rig.makeKey()
                rig.world.dieAt = rig.world.points + ++point
                runCatching { rig.reply() }
                isThrough = rig.world.points < rig.world.dieAt
                rig.restart()
                runBlocking { rig.world.sender.recover() }
                rig.recover()
                rig.recover()

                val handed = rig.world.radio.handOvers.size
                assertTrue("point $point: $handed", handed <= 1)
                // Before the first note is on disk there is nothing to know the answer by; nothing has gone either.
                if (rig.world.folderRoot
                        .resolve("open_replies")
                        .exists()
                ) {
                    noted++
                    assertTrue(
                        "point $point: ${rig.said} ${rig.world.states()}",
                        handed == 1 || rig.said.isNotEmpty() || rig.isInDoubt(),
                    )
                } else {
                    assertEquals("point $point", 0, handed)
                }
                if (Said.UNSENT in rig.said) assertTrue("point $point", rig.isKept())
            }
        }
        assertTrue(noted > 5 && noted >= point - 2)
    }
}
