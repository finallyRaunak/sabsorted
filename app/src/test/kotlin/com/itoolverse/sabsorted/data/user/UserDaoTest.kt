package com.itoolverse.sabsorted.data.user

import androidx.room3.withWriteTransaction
import app.cash.turbine.test
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.note
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class UserDaoTest {
    @get:Rule val databases = TestDatabases()

    private val dao get() = databases.user.dao()

    private val sends get() = databases.user.sends()

    private fun info(lastChange: Long) =
        DbInfoRow(generationId = "made-up", lastChange = lastChange, importedAt = null, derivedLostAt = null)

    @Suppress("LongParameterList") // One for each thing a test varies.
    private fun spam(
        value: String,
        changeSeq: Long,
        removedAt: Long? = null,
        createdAt: Long = 1,
        type: SpamRuleType = SpamRuleType.WORDS,
        id: Long = 0,
    ) = SpamRuleRow(id, type, value, createdAt, removedAt, changeSeq)

    private fun rule(
        key: String,
        list: SenderList,
        changeSeq: Long,
        removedAt: Long? = null,
        createdAt: Long = changeSeq,
    ) = SenderRuleRow(key, list, createdAt, removedAt, changeSeq)

    @Test
    fun thereIsOneRowOfInformation() =
        runBlocking {
            assertNull(dao.info())

            dao.putInfo(info(1))
            dao.putInfo(info(2))

            assertEquals(2L, dao.info()?.lastChange)
        }

    @Test
    fun notesWithoutAMessageStandBesideEachOther() =
        runBlocking {
            dao.insertNote(note(providerId = null))
            dao.insertNote(note(providerId = null))

            assertEquals(2, dao.unmatchedNotes(0, 10).size)
        }

    @Test
    fun twoNotesCannotNameOneMessage() {
        runBlocking {
            dao.insertNote(note(providerId = 1))
            dao.insertNote(note(providerId = 1, kind = MessageKind.MMS))
        }

        assertThrows(Exception::class.java) { runBlocking { dao.insertNote(note(providerId = 1, starredAt = 5)) } }
        assertNull(runBlocking { dao.notesAt(MessageKind.SMS, listOf(1)).single().starredAt })
    }

    @Test
    fun notesAreFoundByMessageByNumberAndByPrint() =
        runBlocking {
            val first = dao.insertNote(note(providerId = 1, fingerprint = "same"))
            val loose = dao.insertNote(note(providerId = null, fingerprint = "same"))
            dao.insertNote(note(providerId = 2))

            assertEquals(listOf(first), dao.notesAt(MessageKind.SMS, listOf(1, 9)).map { it.id })
            assertEquals(listOf(first, loose), dao.notesByFingerprint(listOf("same")).map { it.id })
            assertEquals(listOf(loose), dao.notesById(listOf(loose)).map { it.id })
        }

    @Test
    fun aChangedNoteKeepsItsNumber() =
        runBlocking {
            val id = dao.insertNote(note(providerId = 1))

            assertEquals(1, dao.updateNote(note(providerId = null, id = id, starredAt = 7)))

            assertEquals(listOf(id to 7L), dao.unmatchedNotes(0, 10).map { it.id to it.starredAt })
            assertEquals(emptyList<Long>(), dao.unmatchedNotes(id, 10).map { it.id })
        }

    @Test
    fun theNotesOfOneChangeArePaged() =
        runBlocking {
            val first = dao.insertNote(note(providerId = 1, changeSeq = 3))
            dao.insertNote(note(providerId = 2, changeSeq = 4))
            val second = dao.insertNote(note(providerId = 3, changeSeq = 3))

            assertEquals(listOf(first), dao.notesChangedAt(3, 0, 1).map { it.id })
            assertEquals(listOf(second), dao.notesChangedAt(3, first, 1).map { it.id })
        }

    @Test
    fun everyRuleOfOneChangeComesAtOnce() =
        runBlocking {
            val many = (1..600).map { "sender-$it" }
            many.forEach { dao.upsertSenderRule(rule(it, SenderList.BLOCKED, 2)) }
            dao.upsertSenderRule(rule("sender-0", SenderList.BLOCKED, 3))
            dao.upsertChatDecision(ChatDecisionRow("chat-a", 1, null, 2))
            dao.upsertCorrection(SenderCorrectionRow("sender-1", Category.MONEY, 1, null, 2))
            dao.upsertSpamRule(spam("made up", 2))

            assertEquals(600, dao.sendersChangedAt(2).size)
            assertEquals(listOf("chat-a"), dao.chatsChangedAt(2).map { it.chatKey })
            assertEquals(listOf("sender-1"), dao.correctionsChangedAt(2).map { it.senderKey })
            assertEquals(listOf("made up"), dao.spamRulesChangedAt(2).map { it.value })
        }

    @Test
    fun theNextNumberInUseIsFoundInEveryTable() =
        runBlocking {
            assertNull(dao.nextChangeAfter(0))
            dao.insertNote(note(providerId = 1, changeSeq = 9))
            dao.upsertChatDecision(ChatDecisionRow("chat-a", 1, null, 7))
            dao.upsertSenderRule(rule("sender-a", SenderList.MUTED, 5))
            dao.upsertCorrection(SenderCorrectionRow("sender-a", Category.MONEY, 1, null, 3))
            dao.upsertSpamRule(spam("made up", 1))

            val inUse = generateSequence(dao.nextChangeAfter(0)) { runBlocking { dao.nextChangeAfter(it) } }

            assertEquals(listOf(1L, 3L, 5L, 7L, 9L), inUse.toList())
        }

    @Test
    fun aSecondWriteOfARuleChangesItAndAddsNone() =
        runBlocking {
            dao.upsertChatDecision(ChatDecisionRow("chat-a", 1, null, 1))
            dao.upsertChatDecision(ChatDecisionRow("chat-a", null, 2, 2))
            dao.upsertSenderRule(rule("sender-a", SenderList.TRUSTED, 1))
            dao.upsertSenderRule(rule("sender-a", SenderList.TRUSTED, 2, removedAt = 5))
            dao.upsertCorrection(SenderCorrectionRow("sender-a", Category.MONEY, 1, null, 1))
            dao.upsertCorrection(SenderCorrectionRow("sender-a", Category.MONEY, 1, 6, 2))

            val chats = dao.chatDecisions(listOf("chat-a", "chat-b"))
            assertEquals(listOf(null to 2L), chats.map { it.pinnedAt to it.mutedAt })
            assertEquals(listOf("chat-a"), dao.allChatDecisions().map { it.chatKey })
            assertEquals(listOf(5L), dao.senderRules().map { it.removedAt })
            assertEquals(listOf(6L), dao.corrections().map { it.removedAt })
        }

    @Test
    fun aWordRuleAddedAgainIsSavedUnderItsFirstNumber() =
        runBlocking {
            val id = dao.upsertSpamRule(spam("made up", 1))
            dao.upsertSpamRule(spam("made up", 2, removedAt = 3, id = id))

            val again = dao.upsertSpamRule(spam("made up", 4, createdAt = 8))

            assertEquals(id, again)
            val rule = dao.spamRules().single()
            assertEquals(listOf(8L, null, 4L), listOf(rule.createdAt, rule.removedAt, rule.changeSeq))
        }

    @Test
    fun aSenderRuleAndAWordRuleWithOneValueAreTwo() =
        runBlocking {
            dao.upsertSpamRule(spam("made up", 1))
            dao.upsertSpamRule(spam("made up", 2, type = SpamRuleType.SENDER))

            assertEquals(2, dao.spamRules().size)
        }

    @Test
    fun aListShowsWhoIsOnItNow() =
        runBlocking {
            dao.observeList(SenderList.BLOCKED).test {
                assertEquals(emptyList<String>(), awaitItem())
                dao.upsertSenderRule(rule("sender-a", SenderList.BLOCKED, 1))
                assertEquals(listOf("sender-a"), awaitItem())
                databases.user.withWriteTransaction {
                    dao.upsertSenderRule(rule("sender-b", SenderList.BLOCKED, 2))
                    dao.upsertSenderRule(rule("sender-c", SenderList.TRUSTED, 2))
                }
                assertEquals(listOf("sender-b", "sender-a"), awaitItem())
                dao.upsertSenderRule(rule("sender-a", SenderList.BLOCKED, 3, removedAt = 4, createdAt = 1))
                assertEquals(listOf("sender-b"), awaitItem())
            }
        }

    @Test
    fun theSpamRulesShownAreTheLiveOnesNewestFirst() =
        runBlocking {
            dao.upsertSpamRule(spam("older", 1, createdAt = 1))
            dao.upsertSpamRule(spam("removed", 2, removedAt = 9, createdAt = 2))
            dao.upsertSpamRule(spam("newer", 3, createdAt = 3))

            dao.observeSpamRules().test {
                assertEquals(listOf("newer", "older"), awaitItem().map { it.value })
            }
        }

    @Test
    fun aDecisionThatFailsHalfWayChangesNothing() {
        runBlocking {
            dao.putInfo(info(1))

            runCatching {
                databases.user.withWriteTransaction<Unit> {
                    dao.putInfo(info(2))
                    dao.insertNote(note(providerId = 1, changeSeq = 2))
                    dao.upsertSpamRule(spam("made up", 2))
                    error("made-up failure")
                }
            }

            assertEquals(1L, dao.info()?.lastChange)
            assertNull(dao.nextChangeAfter(0))
        }
    }

    private fun picture(
        id: Long,
        state: SendState,
    ) = SendRow(
        id = id,
        operationId = id,
        chatKey = "made-up chat",
        recipient = "+15550000001",
        body = "made up",
        simSlot = 0,
        simSubId = 1,
        kind = MessageKind.MMS,
        fingerprint = "f",
        exactPrint = "e",
        messageDateMs = id,
        providerId = id,
        state = state,
    )

    @Test
    fun aStartReadsOnlyThePictureMessagesWithSomethingLeftToDo() =
        runBlocking {
            SendState.entries.forEachIndexed { index, state -> sends.insertSend(picture(index + 1L, state)) }

            val left = sends.openPictureSends().map { it.state }.toSet()

            assertEquals(SendState.entries.toSet() - SendState.SENT - SendState.DELIVERED, left)
        }

    @Test
    fun aSentPictureMessageHasSomethingLeftWithoutARowOrWhileARowIsStillToBeMoved() =
        runBlocking {
            sends.insertSend(picture(1, SendState.SENT).copy(providerId = null))
            val moving = OperationRow(2, OperationType.SEND, OperationState.DONE, "made-up", 0, 0, errorCode = "box")
            sends.insertOperation(moving)
            sends.insertSend(picture(2, SendState.SENT))
            sends.insertSend(picture(3, SendState.DELIVERED))

            assertEquals(setOf(1L, 2L), sends.openPictureSends().map { it.id }.toSet())
        }
}
