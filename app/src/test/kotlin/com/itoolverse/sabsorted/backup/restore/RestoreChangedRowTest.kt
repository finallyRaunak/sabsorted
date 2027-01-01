// A row of the store that is ours in another form, against a row that is another message: two of sender, time
// and text tell them apart. A changed one is never added again and gets nothing that hides it.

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

class RestoreChangedRowTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val first = MessageRef(MessageKind.SMS, FIRST_ADDED)
    private val choices = BackupRecord.MessageNote(n = 1, starredAt = TIME, binAt = TIME, archivedAt = TIME)

    private fun row(
        id: Long = FIRST_ADDED,
        address: String = phoneSender(1),
        words: String = WORDS,
        date: Long = SENT_AT,
        box: MessageBox = MessageBox.INBOX,
    ) = storedSms(id, address, words, date, box)

    // Right after the first insert.
    private fun RestoreWorld.afterFirstInsert(work: () -> Unit) {
        var isDone = false
        adding.after = {
            if (it == "insertSms" && !isDone) {
                isDone = true
                work()
            }
        }
    }

    private suspend fun RestoreWorld.added() = engine.progress.first().added

    private suspend fun RestoreWorld.assertStarredAndNotHidden(ref: MessageRef) {
        val note = noteOf(ref)
        assertNotNull(note?.starredAt)
        assertNull(note?.binAt)
        assertNull(note?.archivedAt)
    }

    private fun takenAsOurs(held: StoredMessage) =
        world.run {
            file(sms(1), choices)
            afterFirstInsert { sync.store.replace(held.ref, held) }

            restore()

            assertEquals(OperationState.DONE, state())
            assertEquals(1, messages().size)
            assertEquals(1, added())
            assertStarredAndNotHidden(first)
        }

    @Test
    fun anotherTextAtTheReturnedIdIsOursChanged() = takenAsOurs(row(words = "Made-up shortened"))

    @Test
    fun anotherTimeAtTheReturnedIdIsOursChanged() = takenAsOurs(row(date = SENT_AT + 90_000))

    @Test
    fun anotherSenderAtTheReturnedIdIsOursChanged() = takenAsOurs(row(address = phoneSender(2)))

    private fun anotherMessage(held: StoredMessage) =
        world.run {
            file(sms(1), choices)
            afterFirstInsert { sync.store.replace(held.ref, held) }

            restore()

            assertEquals(2, messages().size)
            assertEquals(1, added())
            assertNull(noteOf(first))
            val own = messages().single { it.ref != first }
            assertNotNull(noteOf(own.ref)?.binAt)
        }

    @Test
    fun onlyTheSenderAgreeingIsAnotherMessage() =
        anotherMessage(row(words = "Made-up other words", date = SENT_AT + 90_000))

    @Test
    fun onlyTheTimeAgreeingIsAnotherMessage() =
        anotherMessage(row(address = phoneSender(2), words = "Made-up other words"))

    @Test
    fun onlyTheTextAgreeingIsAnotherMessage() = anotherMessage(row(address = phoneSender(2), date = SENT_AT + 90_000))

    @Test
    fun theOtherBoxIsAnotherMessageWhateverAgrees() = anotherMessage(row(box = MessageBox.SENT))

    @Test
    fun aFailedOneThatCameBackChangedGetsNoSendRecord() =
        world.run {
            file(sms(1, box = FileBox.FAILED, sendState = FileSendState.FAILED))
            afterFirstInsert { sync.store.replace(first, row(date = SENT_AT + 90_000, box = MessageBox.FAILED)) }

            restore()

            assertEquals(1, messages().size)
            assertEquals(
                0,
                sync.user
                    .sends()
                    .sendsNaming(MessageKind.SMS, FIRST_ADDED, "")
                    .size,
            )
        }

    // Our row moves to [rows], and another message takes the returned id.
    private fun RestoreWorld.move(vararg rows: StoredMessage) =
        afterFirstInsert {
            sync.store.replace(first, row(address = phoneSender(2), words = "Made-up other words"))
            rows.forEach { sync.store.add(it) }
        }

    @Test
    fun aChangedRowUnderAnotherIdIsFoundAndNotAddedAgain() =
        world.run {
            file(sms(1), choices)
            val moved = row(id = 20_000, date = SENT_AT + 90_000)
            move(moved)

            restore()

            assertEquals(2, messages().size)
            assertEquals(1, added())
            assertStarredAndNotHidden(moved.ref)
        }

    @Test
    fun anEqualRowIsTakenBeforeAChangedOneWithALowerId() =
        world.run {
            file(sms(1), choices)
            val alike = row(id = 20_000, date = SENT_AT + 90_000)
            val equal = row(id = 20_001)
            move(alike, equal)

            restore()

            assertNotNull(noteOf(equal.ref)?.binAt)
            assertNull(noteOf(alike.ref))
        }

    @Test
    fun anIdSaidTwiceLeavesNeitherMessageOut() =
        world.run {
            file(sms(1), sms(2))
            afterFirstInsert {
                sync.store.remove(first)
                adding.reuseId = true
            }

            restore()

            assertEquals(2, messages().size)
            assertEquals(2, added())
        }

    @Test
    fun anIdWithNoRowIsInsertedAgain() =
        world.run {
            file(sms(1))
            afterFirstInsert { sync.store.remove(first) }

            restore()

            assertEquals(1, messages().size)
            assertEquals(1, added())
        }

    @Test
    fun aRefusedOneTakesNoArrivingLookAlike() =
        world.run {
            file(sms(1))
            adding.badWord = WORDS
            var hasArrived = false
            sync.store.onCall = { call ->
                if (call == "stubs" && !hasArrived) {
                    hasArrived = true
                    sync.store.add(row(20_000, date = SENT_AT + 90_000))
                }
            }

            restore()

            assertEquals(0, added())
            assertEquals(1, engine.progress.first().refused)
        }

    @Test
    fun aRefusedTwinIsNotFoundInTheOneThatWasTaken() =
        world.run {
            file(sms(1, body = WORDS, date = SENT_AT), sms(2, body = WORDS, date = SENT_AT))
            afterFirstInsert { adding.refuse = 2 }

            restore()

            assertEquals(1, messages().size)
            assertEquals(1, added())
            assertEquals(1, engine.progress.first().refused)
        }

    @Test
    fun aStoreSilentOnTheReturnedIdPausesWithNothingRefused() =
        world.run {
            file(sms(1))
            afterFirstInsert {
                sync.store.onCall = {
                    if (it == "read") {
                        sync.store.onCall = {}
                        sync.store.failNext = 1
                    }
                }
            }

            restore()

            assertEquals(OperationState.PAUSED, state())
            engine.goOn()
            assertEquals(OperationState.DONE, state())
            assertEquals(1, messages().size)
        }
}
