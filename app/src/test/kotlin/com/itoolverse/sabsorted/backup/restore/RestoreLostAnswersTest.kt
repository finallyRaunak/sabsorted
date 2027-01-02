// A store or a database that answers wrongly or not at all while messages are added.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private val PICTURE = byteArrayOf(5, 6, 7, 8)

private fun unsent(n: Int) =
    sms(n, body = "Made-up unsent", date = TIME, box = FileBox.FAILED, sendState = FileSendState.FAILED)

class RestoreLostAnswersTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.execute(sql: String) {
        sync.user.useWriterConnection { connection -> connection.usePrepared(sql) { it.step() } }
    }

    private suspend fun RestoreWorld.records() = messages().sumOf { sends(it.ref.id).size }

    private suspend fun RestoreWorld.sends(id: Long) = sync.user.sends().sendsNaming(MessageKind.SMS, id, "")

    private suspend fun RestoreWorld.picture() {
        file(mms(1, listOf(picturePart(0, PICTURE))), chunk(1, 0, PICTURE))
    }

    @Test
    fun anSmsWrittenAndAnsweredAsFailedIsThereOnce() =
        world.run {
            file(unsent(1))
            adding.lostInsert = true

            restore()

            assertEquals(1 to 0, messages().size to lastState().skipped)
            assertEquals(1, records())
            assertTrue(sync.rows().all { it.codeAlerted })
        }

    @Test
    fun ofTwoEqualOnesWithOneAnswerLostThereAreTwo() =
        world.run {
            file(unsent(1), unsent(2))
            adding.loseNext = 1

            restore()

            assertEquals(2 to 0, messages().size to lastState().skipped)
            assertEquals(2, records())
        }

    @Test
    fun aPictureMovedAndAnsweredAsNotIsThereOnce() =
        world.run {
            picture()
            adding.lostMove = true

            restore()

            assertEquals(1 to 0, messages().size to lastState().skipped)
            assertEquals(0, messages().count { it.box == MessageBox.DRAFT })
        }

    @Test
    fun aSendRecordThatCannotBeWrittenLeavesTheAddedOnesNoted() =
        world.run {
            file(unsent(1), sms(2, read = false))
            execute("CREATE TRIGGER made_up BEFORE INSERT ON send BEGIN SELECT RAISE(ABORT, 'made up'); END")

            restore()

            assertEquals(OperationState.DONE, state())
            assertEquals(2, sync.rows().size)
            assertTrue(sync.rows().all { it.codeAlerted })
        }

    @Test
    fun aSendOfADeletedMessageAtTheSameIdKeepsItsChat() =
        world.run {
            sync.user.sends().insertOperation(
                OperationRow(7, OperationType.SEND, OperationState.FAILED, null, TIME, TIME),
            )
            sync.user.sends().insertSend(staleSend(7, 10_001, "made-up-other", "made-up-chat"))
            file(unsent(1))

            restore()

            val stale = sends(10_001).single { it.exactPrint == "made-up-other" }
            assertEquals("made-up-chat", stale.chatKey)
        }

    private fun staleSend(
        operation: Long,
        providerId: Long,
        print: String,
        chat: String,
    ) = SendRow(
        id = operation,
        operationId = operation,
        chatKey = chat,
        recipient = "",
        kind = MessageKind.SMS,
        providerId = providerId,
        fingerprint = print,
        exactPrint = print,
        body = null,
        messageDateMs = 1,
        simSlot = null,
        simSubId = null,
        state = SendState.FAILED,
    )

    @Test
    fun aDatabaseThatFailsInTheLightPassIsNotTheStoresDoing() =
        world.run {
            file(sms(1))
            lightPassEnd = PassEnd.FAILED

            restore()

            assertEquals("PAUSED" to "DATA_UNAVAILABLE", state().toString() to problem())
        }

    @Test
    fun aStoreThatIsSilentInTheLightPassIsSaidToBe() =
        world.run {
            file(sms(1))
            lightPassEnd = PassEnd.FAILED
            check(engine.begin(look(), withSettings = false))
            sync.store.failNext = 1

            engine.goOn()

            assertEquals("PAUSED" to "STORE_UNREADABLE", state().toString() to problem())
        }
}
