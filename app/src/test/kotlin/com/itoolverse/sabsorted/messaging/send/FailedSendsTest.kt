package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REFUSED = 1
private const val TEN_MINUTES = 600_000L

class FailedSendsTest {
    private val world = SendWorld()
    private val alerts = FakeMessageAlerts()
    private val onScreen = mutableSetOf<String>()
    private val told = mutableListOf<Pair<AlertKey.Problem, String?>>()
    private var dies = false
    private var failsAfterPosting = 0
    private val sureAtPosting = mutableListOf<Boolean>()

    private val recorded =
        object : MessageAlerts by alerts {
            override fun problem(
                key: AlertKey.Problem,
                chatKey: String?,
            ) {
                if (dies) throw Killed()
                if (key.kind == ProblemKind.UNSENT) sureAtPosting += failed.isSendSure(key)
                world.failsNextFiles = failsAfterPosting
                failsAfterPosting = 0
                told += key to chatKey
                alerts.problem(key, chatKey)
                alerts.listed += key.tag
            }
        }

    private var failed: FailedSends = world.newFailedSends(recorded) { it in onScreen }

    @After
    fun close() = world.close()

    private fun restart() {
        world.restart()
        failed = world.newFailedSends(recorded) { it in onScreen }
    }

    private fun chat(n: Int) = "+9100000000" + n.toString().padStart(2, '0')

    private fun send(n: Int = 1): SendRow {
        world.draft(TEXT, chat(n))
        return runBlocking {
            world.sender.fromBox(chat(n), listOf(chat(n)), 1)
            world.sends().first { it.recipient == chat(n) }
        }
    }

    private fun fail(index: Int = 0) = world.answer(index, REFUSED)

    private fun key(id: Long) = AlertKey.Problem(ProblemKind.UNSENT, id)

    private val many = AlertKey.Problem(ProblemKind.UNSENT_MANY)

    private fun look() = runBlocking { failed.look() }

    @Test
    fun aSendThatFailsLaterIsToldOnceWithItsChatAndIsSurelyNotSent() {
        val send = send()

        fail()
        fail()
        world.waitRunsOut()
        look()

        assertEquals(listOf(key(send.id) to chat(1)), told)
        assertTrue(failed.isSendSure(key(send.id)))
    }

    @Test
    fun aSendThatWentOrMayHaveGoneIsNotTold() {
        val sent = send(1)
        send(2)
        world.answer(0, RESULT_ACCEPTED)

        world.waitRunsOut()

        assertEquals(emptyList<Any>(), told)
        assertFalse(failed.isSendSure(key(sent.id)))
    }

    @Test
    fun aFailureAfterARestartIsTold() {
        val send = send()
        restart()

        fail()

        assertEquals(listOf(key(send.id) to chat(1)), told)
    }

    @Test
    fun aProcessThatEndsBeforeTheAlertTellsItAtTheNextStart() {
        val send = send()
        dies = true
        runCatching { fail() }
        dies = false
        restart()

        world.waitRunsOut()
        restart()
        world.waitRunsOut()

        assertEquals(listOf(key(send.id) to chat(1)), told)
        assertTrue(failed.isSendSure(key(send.id)))
    }

    @Test
    fun theChatOnScreenNeedsNoAlertAlsoLater() {
        send()
        onScreen += chat(1)

        fail()
        onScreen.clear()
        restart()
        world.waitRunsOut()

        assertEquals(emptyList<Any>(), told)
    }

    @Test
    fun anotherTryTakesTheAlertAwayAndItsFailureIsToldAgain() {
        val send = send()
        fail()

        runBlocking { world.sender.retry(send.id, null, send.attempt) }

        assertFalse(alerts.isShowing(key(send.id)))
        fail(1)
        assertEquals(2, told.size)
    }

    @Test
    fun aSendThatIsGoneLosesItsAlert() {
        val send = send()
        fail()

        runBlocking { world.dao.deleteSend(send.id) }
        look()

        assertFalse(alerts.isShowing(key(send.id)))
        assertTrue(key(send.id) in alerts.removed)
    }

    private fun failAll(count: Int) {
        (1..count).forEach { send(it) }
        (0 until count).forEach { fail(it) }
    }

    @Test
    fun upToThreeAtOnceAreToldOneByOne() {
        failAll(3)

        assertEquals(3, told.size)
        assertFalse(alerts.isShowing(many))
    }

    @Test
    fun moreThanThreeAtOnceBecomeOneAlertThatCounts() {
        failAll(20)

        assertEquals(listOf(many.tag), alerts.listed.toList())
        assertEquals(20, failed.count())
        assertEquals(3, told.count { it.first.kind == ProblemKind.UNSENT })
    }

    @Test
    fun aFailureLongAfterOthersIsToldByItself() {
        failAll(3)
        world.now += TEN_MINUTES + 1

        val late = send(9)
        fail(3)

        assertEquals(key(late.id), told.last().first)
    }

    @Test
    fun theCountingAlertGoesWithTheLastOfItsSends() {
        failAll(4)

        runBlocking { world.sends().forEach { world.dao.deleteSend(it.id) } }
        look()

        assertFalse(alerts.isShowing(many))
        assertEquals(0, failed.count())
    }

    @Test
    fun itIsKnownToBeSureBeforeTheAlertIsBuilt() {
        send()

        fail()

        assertEquals(listOf(true), sureAtPosting)
    }

    @Test
    fun aRetryIsNotSureUntilItFailsAgain() {
        val send = send()
        fail()
        world.radio.throwsAfterRecording = true

        runBlocking { world.sender.retry(send.id, null, send.attempt) }
        look()

        assertFalse(failed.isSendSure(key(send.id)))
    }

    @Test
    fun aNoteThatCouldNotBeWrittenIsWrittenAtTheNextLook() {
        send()
        failsAfterPosting = 1
        fail()

        look()
        restart()
        world.waitRunsOut()

        assertEquals(1, told.size)
    }

    @Test
    fun whileAnotherTryIsHandedOverItIsNotSure() {
        val send = send()
        fail()
        var isSureThen: Boolean? = null
        world.atSend = { isSureThen = failed.isSendSure(key(send.id)) }

        runBlocking { world.sender.retry(send.id, null, send.attempt) }

        assertEquals(false, isSureThen)
    }

    // The note still stands at the last attempt, as where it could not be written.
    @Test
    fun aLaterTryThatIsOnItsWayIsNotSureThoughTheNoteIsOfTheLast() {
        val send = send()
        fail()
        world.failsFiles = true
        runBlocking { world.sender.retry(send.id, null, send.attempt) }
        world.failsFiles = false
        restart()

        look()

        assertFalse(failed.isSendSure(key(send.id)))
    }

    @Test
    fun anAlertOfAnotherPartForASendThatIsSentIsNotPosted() {
        val send = send()
        world.answer(0, RESULT_ACCEPTED)

        runBlocking { failed.post(key(send.id), chat(1), isSure = true) }

        assertEquals(emptyList<Any>(), told)
    }

    @Test
    fun aProcessThatEndsAsAnotherPartPostsLeavesItToBeTold() {
        val send = send()
        runBlocking { world.dao.move(send.id, SendState.SENDING, SendState.FAILED) }
        dies = true
        runCatching { runBlocking { failed.post(key(send.id), chat(1), isSure = true) } }
        dies = false
        restart()

        look()

        assertEquals(listOf(key(send.id) to chat(1)), told)
    }

    // The next try ends in doubt, and its process before the watch of it.
    @Test
    fun notSentGoesWhereALaterTryWasNeverWatched() {
        val send = send()
        fail()
        world.atSend = { world.dieAt = world.points + 1 }
        runCatching { runBlocking { world.sender.retry(send.id, null, send.attempt) } }
        world.atSend = {}
        restart()
        runBlocking { world.dao.move(send.id, SendState.SENDING, SendState.UNKNOWN) }

        look()

        assertFalse(alerts.isShowing(key(send.id)))
    }

    // The process ends once Android has the message, before the note of the watch is made.
    private fun handOverAndDie(): Long {
        world.draft(TEXT, chat(1))
        world.atSend = { world.dieAt = world.points + 1 }
        runCatching { runBlocking { world.sender.fromBox(chat(1), listOf(chat(1)), 1) } }
        world.atSend = {}
        restart()
        return world.sends().single().id
    }

    @Test
    fun aFailureAfterAHandOverThatWasNeverNotedIsTold() {
        val id = handOverAndDie()

        fail()

        assertEquals(listOf(key(id) to chat(1)), told)
    }

    /** The process ends [point] steps into the failure. True where it got through before that. */
    private fun failsAndEndsAt(point: Int): Boolean {
        val id = handOverAndDie()
        world.dieAt = world.points + point
        runCatching { fail() }
        val isThrough = world.points < world.dieAt
        restart()
        world.waitRunsOut()

        // Posted and not yet noted as told, it is posted again, under the same tag.
        val isFailed = world.states().single() == SendState.FAILED
        if (isFailed) assertEquals("point $point", listOf(key(id) to chat(1)), told.distinct())
        return isThrough
    }

    @Test
    fun aFailureLeftUnworkedByAnEndedProcessIsToldAtTheStart() {
        var point = 0
        var isThrough = false
        while (!isThrough) {
            val phone = FailedSendsTest()
            try {
                isThrough = phone.failsAndEndsAt(++point)
            } finally {
                phone.close()
            }
        }
    }

    // Both are asked while an alert is built, where no file is read.
    @Test
    fun whatTheBuilderAsksIsInMemoryOnceTheNoteWasLookedAt() {
        failAll(4)
        val first = send(5)
        world.now += TEN_MINUTES + 1
        fail(4)
        restart()

        assertEquals(0, failed.count())
        assertFalse(failed.isSendSure(key(first.id)))
        look()

        assertEquals(4, failed.count())
        assertTrue(failed.isSendSure(key(first.id)))
    }

    @Test
    fun theNoteHoldsNoTextAndNoNumber() {
        send()
        fail()

        val files = world.filesText()

        assertFalse(TEXT in files)
        assertFalse(chat(1) in files)
    }
}
