// One test for each step of adding that the ordinary made-up phone does not run into.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private val PICTURE = byteArrayOf(5, 6, 7, 8)

private fun unsent(
    n: Int,
    address: String = phoneSender(1),
) = sms(n, body = "Made-up unsent", address = address, box = FileBox.FAILED, sendState = FileSendState.FAILED)

private fun refusedPictures(count: Int) =
    (1..count).flatMap {
        listOf(mms(it, listOf(picturePart(0, PICTURE)), subject = "Made-up bad"), chunk(it, 0, PICTURE))
    }

class RestoreWatchedTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.drafts() = messages().count { it.box == MessageBox.DRAFT }

    private suspend fun RestoreWorld.sendRows(id: Long) = sync.user.sends().sendsNaming(MessageKind.SMS, id, "")

    private suspend fun RestoreWorld.onePicture() {
        file(mms(1, listOf(picturePart(0, PICTURE))), chunk(1, 0, PICTURE))
    }

    @Test
    fun oneRefusalIsTriedOnceMore() =
        world.run {
            file(sms(1), sms(2))
            adding.refuse = 1

            restore()

            assertEquals(2 to 0, messages().size to lastState().skipped)
        }

    @Test
    fun aRefusedPictureIsTriedOnceMore() =
        world.run {
            onePicture()
            adding.refuse = 1

            restore()

            assertEquals(1 to 0, messages().size to lastState().skipped)
        }

    @Test
    fun manyRefusalsDoNotPauseWhereSomethingOfTheFileIsHere() =
        world.run {
            sync.store.add(storedSms(1, body = "Made-up message 1", dateMs = TIME + 1_000))
            file(sms(1), *(2..26).map { sms(it, body = "Made-up bad $it") }.toTypedArray())
            adding.badWord = "bad"

            restore()

            assertEquals(OperationState.DONE to 25, state() to lastState().skipped)
        }

    @Test
    fun picturesThatAreAllRefusedCountAsRefusals() =
        world.run {
            file(*refusedPictures(25).toTypedArray())
            adding.badWord = "bad"

            restore()

            assertEquals("PAUSED" to "STORE_UNREADABLE", state().toString() to problem())
        }

    @Test
    fun aDraftThatCannotBeRemovedKeepsItsIdAndNoOtherIsBegun() =
        world.run {
            onePicture()
            check(engine.begin(look(), withSettings = false))
            adding.dieAt = adding.steps + 3
            runCatching { engine.goOn() }
            adding.dieAt = Int.MAX_VALUE
            restart()
            val left = lastState().writingTrId
            assertNotNull(left)
            adding.refuseDelete = true

            engine.goOn()

            assertEquals("PAUSED" to left, state().toString() to lastState().writingTrId)
            assertEquals(1, drafts())
            adding.refuseDelete = false
            engine.goOn()
            assertEquals(1 to 0, messages().size to drafts())
        }

    @Test
    fun aDraftOfARestoreThatIsOverIsRemovedAtTheNextStart() =
        world.run {
            onePicture()
            check(engine.begin(look(), withSettings = false))
            adding.dieAt = adding.steps + 3
            runCatching { engine.goOn() }
            adding.dieAt = Int.MAX_VALUE
            restart()
            adding.refuseDelete = true
            engine.stop()
            assertEquals("FAILED" to 1, state().toString() to drafts())
            adding.refuseDelete = false
            restart()

            engine.clearLeftovers()

            assertEquals(0, drafts())
            assertEquals(null, lastState().writingTrId)
        }

    @Test
    fun aSendRecordIsMadeWhileTheRowIsHeld() =
        world.run {
            file(unsent(1))
            var isHeld = false
            onNow = { if (sync.lock.isHeld) isHeld = true }

            restore()

            assertTrue(isHeld)
        }

    @Test
    fun theSendRecordTakesTheChatOfTheRow() =
        world.run {
            // The row reads the number without its country as one of the country noted for the message.
            val local = phoneSender(1).removePrefix("+91")
            file(unsent(1, local))
            adding.after = { name ->
                if (name == "insertSms") {
                    runBlocking {
                        sync.addNote(messages().single()) { it.copy(country = "US", decidedAt = null) }
                    }
                }
            }

            restore()

            val row = sync.rows().single()
            assertEquals(row.chatKey, sendRows(row.providerId).single().chatKey)
        }

    @Test
    fun aSendThatIsRecordedAlreadyIsNotRecordedAgain() =
        world.run {
            val print = printsOf(storedSms(10_001, body = "Made-up unsent", dateMs = TIME + 1_000), OwnNumbers())
            val message = storedSms(10_001, phoneSender(1), "Made-up unsent", TIME + 1_000, MessageBox.FAILED)
            val exact = printsOf(message, OwnNumbers()).exact
            sync.user.sends().insertOperation(
                OperationRow(7, OperationType.SEND, OperationState.FAILED, null, TIME, TIME),
            )
            sync.user.sends().insertSend(
                SendRow(
                    id = 7,
                    operationId = 7,
                    chatKey = "made-up-chat",
                    recipient = "",
                    kind = MessageKind.SMS,
                    providerId = 10_001,
                    fingerprint = print.fingerprint,
                    exactPrint = exact,
                    body = null,
                    messageDateMs = TIME + 1_000,
                    simSlot = null,
                    simSubId = null,
                    state = SendState.FAILED,
                ),
            )
            file(unsent(1))

            restore()

            assertEquals(1, sendRows(10_001).size)
        }

    // Found broken once gone through, which a run that hears the stop in time never gets to.
    @Test
    fun aStopIsHeardWhileTheFileIsGoneThrough() =
        world.run {
            file(sms(1), sms(2))
            check(engine.begin(look(), withSettings = false))
            coroutineScope {
                var stopping = false
                files.onRead = {
                    if (!stopping) {
                        stopping = true
                        launch(start = CoroutineStart.UNDISPATCHED) { engine.stop() }
                        files.file = FakeFile(files.file.records, damagedAfter = 1)
                    }
                }
                engine.goOn()
            }

            assertEquals("FAILED" to "ENDED", state().toString() to problem())
        }

    @Test
    fun everyMessageOfThePhoneHasItsRowBeforeTheWaitingNotesAreMatched() =
        world.run {
            sync.store.add(storedSms(1, body = "Made-up message of before", dateMs = TIME))
            file(sms(2), BackupRecord.MessageNote(n = 2, starredAt = TIME))
            lightPassEnd = PassEnd.CLEAN

            restore()

            assertEquals(2, sync.rows().size)
        }

    @Test
    fun anotherMessageOfTheSameWordsUnderTheSameIdIsNotTheAddedOne() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, binAt = TIME))
            var isDone = false
            adding.after = { name ->
                if (name == "insertSms" && !isDone) {
                    isDone = true
                    val added = runBlocking { messages().single() }
                    sync.store.remove(added.ref)
                    val later = added.dateMs + 90_000
                    sync.store.add(storedSms(added.ref.id, phoneSender(2), added.body, later))
                }
            }

            restore()

            val (other, ofFile) = messages().partition { it.dateMs == TIME + 91_000 }
            assertEquals(null, noteOf(other.single().ref)?.binAt)
            assertEquals(1, ofFile.size)
        }
}
