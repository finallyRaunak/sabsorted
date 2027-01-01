package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OTHER = "+910000000002"
private const val FIRST = "made-up first"
private const val SECOND = "made-up second"

/** The phone's clock went back: a later answer is given the date of an earlier one. */
class ReplyClockTest {
    private val rig = ReplyRig()

    @After
    fun close() = rig.close()

    private fun ReplyRig.first(text: String = FIRST) = want(text)

    private fun ReplyRig.second(
        text: String = SECOND,
        chat: String = OTHER,
    ) = want(text, tag = "SMS:2:$CAME_MS", chat = chat)

    /** The process ends while the answer waits to be sent: it is noted, and nothing of it is saved. */
    private fun ReplyRig.endsBeforeSaving(want: AlertWant) =
        runBlocking {
            world.lock.lock()
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { action.reply(want) }
            waiting.cancel()
            world.lock.unlock()
        }

    private fun ReplyRig.withBoth(sender: String = OTHER) {
        makeKey()
        add()
        add(id = 2, sender = sender)
    }

    /** A new process, whose clock gives [date] again. */
    private fun ReplyRig.restartAt(date: Long) {
        restart()
        world.now = date
    }

    private fun ReplyRig.dates() = world.sends().map { it.messageDateMs }

    private fun ReplyRig.statesOf(text: String) = world.sends().filter { it.body == text }.map { it.state }

    private fun ReplyRig.openTexts() = world.openReplies().all().map { it.text }

    private fun ReplyRig.assertSecondKept(
        chat: String,
        text: String,
        state: SendState = SendState.FAILED,
    ) {
        repeat(2) {
            recover()
            val kept = world.sends().filter { it.chatKey == chat && it.state == state }
            assertEquals(listOf(text), kept.map { it.body })
        }
        assertEquals(listOf(Said.UNSENT), said)
        assertEquals(listOf(ASKED_BY), addresses())
        assertEquals(emptyList<String>(), openTexts())
    }

    @Test
    fun aSendInAnotherChatWithTheSameDateDoesNotDropTheAnswer() {
        rig.withBoth()
        rig.reply(rig.first())
        val date = rig.dates().single()
        rig.restartAt(date)
        rig.endsBeforeSaving(rig.second())
        assertEquals(listOf(SECOND), rig.openTexts())
        rig.restart()

        rig.assertSecondKept(OTHER, SECOND)
        assertEquals(listOf(SendState.SENDING), rig.statesOf(FIRST))
    }

    @Test
    fun norDoesOneOfTheSameWordsToTheSamePerson() {
        rig.withBoth(sender = ASKED_BY)
        rig.reply(rig.first(ANSWERED))
        val date = rig.dates().single()
        rig.restartAt(date)
        rig.endsBeforeSaving(rig.second(ANSWERED, chat = ASKED_BY))
        rig.restart()

        rig.assertSecondKept(ASKED_BY, ANSWERED)
        assertEquals(listOf(SendState.SENDING, SendState.FAILED), rig.statesOf(ANSWERED).sorted())
        assertEquals(
            2,
            rig.world.store.rows.size,
        )
    }

    @Test
    fun twoLeftAnswersOfTheSameDateAreBothKept() {
        rig.withBoth()
        val date = rig.world.now
        rig.endsBeforeSaving(rig.first())
        rig.restartAt(date)
        rig.endsBeforeSaving(rig.second())
        rig.restart()

        rig.recover()
        rig.recover()

        assertEquals(listOf(SendState.FAILED), rig.statesOf(FIRST))
        assertEquals(listOf(SendState.FAILED), rig.statesOf(SECOND))
        assertEquals(listOf(Said.UNSENT, Said.UNSENT), rig.said)
        assertEquals(emptyList<String>(), rig.addresses())
    }

    // Both are kept as the draft: the mark of the first does not stand for the second.
    @Test
    fun anAnswerOfTheSameDateIsStillAddedToTheDraft() {
        rig.makeKey()
        rig.add()
        rig.privacy = AlertPrivacy(appLock = true)
        val date = rig.world.now
        rig.reply(rig.first())
        rig.restartAt(date)

        rig.reply(rig.want(SECOND))

        assertEquals("$FIRST\n$SECOND", rig.world.draftText(ASKED_BY))
    }

    @Test
    fun anAnswerThatWentIsStillSeenToHaveGone() {
        rig.withBoth()
        rig.reply(rig.first())
        val date = rig.dates().single()
        rig.restartAt(date)
        rig.world.atSend = { rig.world.dieAt = rig.world.points + 3 }
        runCatching { rig.reply(rig.second()) }
        rig.world.atSend = {}
        rig.restart()
        rig.world.answer(1, android.app.Activity.RESULT_OK)

        rig.recover()
        rig.recover()

        assertEquals(listOf(SendState.SENT), rig.statesOf(SECOND))
        assertEquals(emptyList<Said>(), rig.said)
        assertEquals(listOf(ASKED_BY, OTHER), rig.addresses())
        assertEquals(emptyList<String>(), rig.openTexts())
    }

    // Noted before a note had an id: kept, and not taken for the send of that date.
    @Test
    fun anOpenAnswerWithoutAnIdIsKeptBesideASendOfItsDate() {
        rig.withBoth()
        rig.reply(rig.first())
        val date = rig.dates().single()
        rig.restartAt(date)
        rig.endsBeforeSaving(rig.second())
        listOf("open_replies", "quick_replies").forEach { name ->
            val file = rig.world.folderRoot.resolve(name)
            file.writeText(file.readLines().joinToString("") { it.substringBeforeLast(' ') + "\n" })
        }
        rig.restart()

        // Whether it went cannot be known of such a note.
        rig.assertSecondKept(OTHER, SECOND, SendState.UNKNOWN)
    }

    @Test
    fun aDeathAnywhereKeepsTheAnswerBesideTheSendOfTheSameDate() {
        var point = 0
        var isThrough = false
        while (!isThrough) {
            ReplyRig().use { phone ->
                phone.withBoth()
                phone.reply(phone.first())
                val date = phone.dates().single()
                phone.restartAt(date)
                phone.world.dieAt = phone.world.points + ++point
                runCatching { phone.reply(phone.second()) }
                isThrough = phone.world.points < phone.world.dieAt
                phone.restart()
                val isNoted = phone.openTexts().isNotEmpty()
                val wasHanded = OTHER in phone.addresses()

                phone.recover()
                phone.recover()

                assertTrue("point $point: lost", !(isNoted || wasHanded) || phone.isKept(SECOND))
                assertTrue("point $point: kept twice", phone.statesOf(SECOND).size <= 1)
                assertTrue("point $point: sent again", phone.addresses().count { it == OTHER } <= 1)
                // About to be handed over when it ended: the chat says it is not sure, and no alert does.
                val isTold = wasHanded || phone.isInDoubt(SECOND) || Said.UNSENT in phone.said
                assertTrue("point $point: not told", !isNoted || isTold)
                assertEquals("point $point", listOf(SendState.SENDING), phone.statesOf(FIRST))
                assertEquals("point $point", emptyList<String>(), phone.openTexts())
            }
        }
    }
}
