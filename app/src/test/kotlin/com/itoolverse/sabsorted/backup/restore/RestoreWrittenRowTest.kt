// What is taken for the row of an added SMS: only one from the same sender, going the same way, of the same time
// and text. And an insert whose answer was lost is looked for among all rows that are new, however many.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val FIRST_ADDED = 10_001L
private const val WORDS = "Made-up message 1"
private const val SENT_AT = TIME + 1_000
private const val TOO_MANY_PAGES = 200

class RestoreWrittenRowTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val first = MessageRef(MessageKind.SMS, FIRST_ADDED)

    private fun other(
        id: Long = FIRST_ADDED,
        address: String = phoneSender(2),
        box: MessageBox = MessageBox.INBOX,
        words: String = "Made-up other words",
    ) = storedSms(id, address, words, SENT_AT, box)

    // Right after the first insert, another message stands under its id.
    private fun RestoreWorld.replaceFirst(by: StoredMessage) {
        var isDone = false
        adding.after = {
            if (it == "insertSms" && !isDone) {
                isDone = true
                sync.store.replace(by.ref, by)
            }
        }
    }

    private suspend fun RestoreWorld.from(
        address: String,
        box: MessageBox = MessageBox.INBOX,
    ) = messages().filter { it.box == box && it.parties.single().address == address }

    private suspend fun RestoreWorld.assertOtherLeftAlone() {
        assertEquals(OperationState.DONE, state())
        assertNull(noteOf(first)?.binAt)
        assertEquals(emptyList<Any>(), sync.user.sends().sendsNaming(MessageKind.SMS, FIRST_ADDED, ""))
        assertNotNull(noteOf(from(phoneSender(1)).single().ref)?.binAt)
    }

    @Test
    fun anotherSendersMessageUnderTheReturnedIdTakesNothingOfTheFile() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, binAt = TIME))
            replaceFirst(other())

            restore()

            assertOtherLeftAlone()
            assertEquals(2, messages().size)
        }

    @Test
    fun oneGoingTheOtherWayUnderTheReturnedIdIsNotTheAddedOne() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, binAt = TIME))
            replaceFirst(other(address = phoneSender(1), box = MessageBox.SENT, words = WORDS))

            restore()

            assertNull(noteOf(first)?.binAt)
            assertNotNull(noteOf(from(phoneSender(1)).single().ref)?.binAt)
        }

    @Test
    fun aSentOneOfTheSameWordsIsNotTheFailedOne() =
        world.run {
            file(sms(1, box = FileBox.FAILED, sendState = FileSendState.FAILED))
            replaceFirst(other(address = phoneSender(1), box = MessageBox.SENT, words = WORDS))

            restore()

            assertEquals(
                0,
                sync.user
                    .sends()
                    .sendsNaming(MessageKind.SMS, FIRST_ADDED, "")
                    .size,
            )
            assertEquals(1, from(phoneSender(1), MessageBox.FAILED).size)
        }

    @Test
    fun aSendRecordGoesToNoOtherSendersMessage() =
        world.run {
            file(sms(1, box = FileBox.FAILED, sendState = FileSendState.FAILED))
            replaceFirst(other(box = MessageBox.FAILED))

            restore()

            val own = from(phoneSender(1), MessageBox.FAILED).single()
            assertEquals(
                0,
                sync.user
                    .sends()
                    .sendsNaming(MessageKind.SMS, FIRST_ADDED, "")
                    .size,
            )
            assertEquals(
                1,
                sync.user
                    .sends()
                    .sendsNaming(MessageKind.SMS, own.ref.id, "")
                    .size,
            )
        }

    @Test
    fun ofEqualWordsInOneBatchEachSendersChoiceStaysItsOwn() =
        world.run {
            file(
                sms(1, body = WORDS, date = SENT_AT),
                sms(2, body = WORDS, address = phoneSender(2), date = SENT_AT),
                BackupRecord.MessageNote(n = 1, binAt = TIME),
            )
            replaceFirst(other())

            restore()

            assertNotNull(noteOf(from(phoneSender(1)).single().ref)?.binAt)
            from(phoneSender(2)).forEach { assertNull(noteOf(it.ref)?.binAt) }
        }

    @Test
    fun anIdGivenAwayAfterALostAnswerTakesNothingOfTheFile() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, binAt = TIME))
            adding.loseNext = 1
            replaceFirst(other())

            restore()

            assertOtherLeftAlone()
        }

    @Test
    fun aMessageWithNoSenderIsAddedOnce() =
        world.run {
            file(sms(1, address = null), sms(2, address = ""))

            restore()

            assertEquals(2, messages().size)
            assertEquals(0, engine.progress.first().refused)
        }

    @Test
    fun anEmptyAddressTheStoreDoesNotKeepIsStillTheAddedOne() =
        world.run {
            file(sms(1, address = ""))
            replaceFirst(storedSms(FIRST_ADDED, null, WORDS, SENT_AT))

            restore()

            assertEquals(1, messages().size)
            assertEquals(0, engine.progress.first().refused)
        }

    // New rows with lower ids than the written one, as ids given out before that show only now.
    private fun RestoreWorld.arriveAtTheFirstInsert(count: Int) {
        var isDone = false
        adding.after = {
            if (it == "insertSms" && !isDone) {
                isDone = true
                repeat(count) { k ->
                    sync.store.add(storedSms(k + 1L, phoneSender(2), "Made-up arrived $k", TIME + 2_000))
                }
            }
        }
    }

    private suspend fun RestoreWorld.ofFile() = messages().filter { it.parties.single().address == phoneSender(1) }

    private fun lostAmong(others: Int) =
        world.run {
            file(sms(1))
            adding.loseNext = 1
            arriveAtTheFirstInsert(others)

            restore()

            assertEquals(1, ofFile().size)
            assertEquals(1, engine.progress.first().added)
        }

    @Test
    fun aLostAnswerIsFoundWithinOnePage() = lostAmong(99)

    @Test
    fun aLostAnswerIsFoundJustAfterOnePage() = lostAmong(100)

    @Test
    fun aLostAnswerIsFoundPastOnePage() = lostAmong(101)

    @Test
    fun aLostAnswerIsFoundPastManyPages() = lostAmong(450)

    @Test
    fun lostAnswersOfTwinsLeaveAsManyAsTheFileHas() =
        world.run {
            file(sms(1, body = WORDS, date = SENT_AT), sms(2, body = WORDS, date = SENT_AT))
            adding.loseNext = 2
            arriveAtTheFirstInsert(150)

            restore()

            assertEquals(2, ofFile().size)
        }

    @Test
    fun aTwinThatWasThereIsNotTakenForTheLostOne() =
        world.run {
            sync.store.add(storedSms(1, body = WORDS, dateMs = SENT_AT))
            file(sms(1, body = WORDS, date = SENT_AT), sms(2, body = WORDS, date = SENT_AT))
            adding.loseNext = 1

            restore()

            assertEquals(2, ofFile().size)
        }

    @Test
    fun lostAnswersOfAWholeBatchAreEachFound() =
        world.run {
            file(sms(1), sms(2), sms(3))
            adding.loseNext = 3
            arriveAtTheFirstInsert(150)

            restore()

            assertEquals(3, ofFile().size)
        }

    // The store is silent once, at [call] of the look that follows the insert.
    private fun silentInTheLook(call: String) =
        world.run {
            file(sms(1))
            adding.loseNext = 1
            adding.after = { write -> if (write == "insertSms") fail(call) }
            check(engine.begin(look(), withSettings = false))

            engine.goOn()

            assertEquals(OperationState.PAUSED, state())
            sync.store.onCall = {}
            adding.after = {}
            engine.goOn()
            assertEquals(1, ofFile().size)
            assertEquals(listOf(1, 0), listOf(lastState().added, lastState().alreadyHere))
        }

    @Test
    fun aStoreSilentOnItsHighestIdLeavesNothingDouble() = silentInTheLook("highestIds")

    @Test
    fun aStoreSilentOnTheNewRowsLeavesNothingDouble() = silentInTheLook("stubs")

    @Test
    fun aStoreSilentOnReadingThemLeavesNothingDouble() = silentInTheLook("read")

    // The next answer of the store is none.
    private fun RestoreWorld.fail(call: String) {
        sync.store.onCall = {
            if (it == call) {
                sync.store.onCall = {}
                sync.store.failNext = 1
            }
        }
    }

    @Test
    fun rowsThatKeepArrivingDoNotKeepTheLookGoing() =
        world.run {
            file(sms(1))
            adding.refuse = 1
            var pages = 0
            var isArriving = false
            adding.after = { isArriving = false }
            sync.store.onCall = { call ->
                if (call == "highestIds") isArriving = true
                if (call == "stubs" && isArriving) {
                    check(++pages < TOO_MANY_PAGES) { "The look does not end" }
                    sync.store.add(storedSms(20_000L + pages, phoneSender(2), "Made-up arriving", TIME))
                }
            }

            restore()

            assertEquals(1, ofFile().size)
        }
}
