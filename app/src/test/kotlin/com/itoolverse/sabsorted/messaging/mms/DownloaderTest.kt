package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.AckState
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.messaging.mms.pdu.writeNotifyResponse
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class DownloaderTest {
    private val world = DownloadWorld()

    @After
    fun close() = world.close()

    private fun minutes(of: Int): Long {
        world.now += of * MINUTE
        world.port.elapsed += of * MINUTE
        return world.now
    }

    private fun fetched(): com.itoolverse.sabsorted.data.model.MessageRef {
        val notice = world.notice()
        world.fetch(notice)
        return notice
    }

    @Test
    fun aFetchedMessageTakesThePlaceOfItsNoticeAndTheServerIsTold() {
        fetched()
        assertEquals(DownloadState.MMS_DOWNLOADING, world.row().state)
        assertEquals(
            PLACE,
            world.port.fetches
                .single()
                .location,
        )
        assertEquals(0, world.port.answers.size)

        world.answer(textMessage("Hello"))

        world.assertDone()
        assertEquals("Hello", world.inbox().single().body)
        assertEquals(LAB_SENDER, world.inbox().single().sender)
        assertEquals(START_MS / 1_000 * 1_000, world.inbox().single().dateMs)
        assertEquals(1, world.stored.size)
        val answer = world.port.answers.single()
        assertEquals(PLACE, answer.location)
        assertArrayEquals(writeNotifyResponse("T1"), world.files.read(answer.file))

        world.sent()

        assertEquals(AckState.SENT, world.row().ackState)
        assertEquals(emptyList<String>(), world.fileNames())
        assertNull(world.work.request)
    }

    @Test
    fun aFileWrittenAfterTheMessageWasStoredIsRemovedAtTheNextRun() {
        fetched()
        val first = world.port.fetches.single()
        world.answer(textMessage("Hello"))
        world.files.write(first.file, textMessage("Hello"))

        world.recover()

        assertEquals(emptyList<String>(), world.fileNames().filter { it.startsWith("f") })
        assertTrue(first.file in world.port.released)
    }

    @Test
    fun theFileNamesAndAddressesSayNothingOfTheMessage() {
        fetched()

        val call = world.port.fetches.single()

        assertTrue(call.file, Regex("f[0-9]+-1").matches(call.file))
        assertEquals("sabsorted-picture://fetch/${call.address.operationId}/1", call.address.toUriString())
        assertEquals(call.address, call.address.toUriString().toMmsAddress())
    }

    @Test
    fun aRefusedStoreKeepsTheFileAndNeverFetchesAgain() {
        fetched()
        world.tables.refusedMessages = 2

        world.answer(textMessage("Hello"))
        assertEquals(DownloadState.MMS_UNSAVED, world.row().state)
        assertEquals(0, world.port.answers.size)
        assertEquals(1, world.notices().size)
        world.fetch(world.stored.firstOrNull() ?: world.notices().single().ref, byPerson = true)
        assertEquals(DownloadState.MMS_UNSAVED, world.row().state)
        world.recover()

        world.assertDone()
        assertEquals(1, world.port.fetches.size)
    }

    @Test
    fun anUnsavedMessageDoesNotExpire() {
        fetched()
        world.tables.refusedMessages = 1
        world.answer(textMessage("Hello"))
        minutes(TimeUnit.DAYS.toMinutes(3).toInt())

        world.recover()

        world.assertDone()
    }

    @Test
    fun aDraftThatCannotBeRemovedIsNotJoinedByAnother() {
        fetched()
        world.tables.refusedParts = 1
        world.tables.refusesDeletes = true

        world.answer(textMessage("Hello"))
        world.recover()
        world.recover()

        assertEquals(1, world.drafts().size)
        world.tables.refusesDeletes = false
        world.recover()
        world.assertDone()
    }

    @Test
    fun aSinglePartFileWithoutAReportIsFetchedAgain() {
        fetched()
        world.files.write(
            world.port.fetches
                .single()
                .file,
            singlePartMessage("Hel"),
        )

        world.recover()
        assertEquals(DownloadState.MMS_DOWNLOADING, world.row().state)
        minutes(11)
        world.recover()

        assertEquals(2, world.port.fetches.size)
        assertEquals(1, world.notices().size)
        assertEquals(0, world.inbox().size)
        world.answer(singlePartMessage("Hello"))
        world.assertDone()
        assertEquals("Hello", world.inbox().single().body)
    }

    @Test
    fun aSinglePartFileWithoutAReportIsKeptWhenTheServerSaysGone() {
        fetched()
        world.files.write(
            world.port.fetches
                .single()
                .file,
            singlePartMessage("Hel"),
        )
        minutes(11)
        world.recover()

        world.answer(refusal())

        world.assertDone()
        assertEquals("Hel", world.inbox().single().body)
    }

    @Test
    fun aSinglePartFileWithoutAReportIsKeptWhenTheNoticeExpires() {
        fetched()
        world.files.write(
            world.port.fetches
                .single()
                .file,
            singlePartMessage("Hel"),
        )
        minutes(TimeUnit.DAYS.toMinutes(2).toInt())

        world.recover()

        world.assertDone()
        assertEquals(1, world.port.fetches.size)
    }

    @Test
    fun aWholeFileIsUsedWithoutAReport() {
        fetched()
        world.files.write(
            world.port.fetches
                .single()
                .file,
            textMessage("Hello"),
        )

        world.restart()
        world.recover()

        world.assertDone()
    }

    @Test
    fun aNoticeThatCannotBeDeletedIsDeletedAtTheNextTry() {
        fetched()
        world.tables.refusesDeletes = true
        world.answer(textMessage("Hello"))
        assertEquals(1, world.notices().size)
        assertEquals(1, world.inbox().size)
        assertEquals(0, world.port.answers.size)
        world.tables.refusesDeletes = false

        world.recover()

        world.assertDone()
        assertEquals(1, world.port.fetches.size)
    }

    @Test
    fun anAnswerThatDidNotGoIsSentAgainUntilTheExpiryAndThenGivenUp() {
        fetched()
        world.answer(textMessage("Hello"))
        world.sent(isSent = false)
        assertEquals(AckState.DUE, world.row().ackState)
        world.recover()
        assertEquals(1, world.port.answers.size)
        minutes(1)
        world.recover()
        assertEquals(2, world.port.answers.size)

        minutes(TimeUnit.DAYS.toMinutes(2).toInt())
        world.recover()

        assertEquals(AckState.GIVEN_UP, world.row().ackState)
        assertEquals(2, world.port.answers.size)
        assertEquals(1, world.inbox().size)
        assertEquals(emptyList<String>(), world.fileNames())
    }

    @Test
    fun aGroupMessageIsInTheThreadOfAllWhoAreInIt() {
        fetched()

        world.answer(retrievedMessage(PLAIN to "Hi".toByteArray(), to = listOf("+915550000007", "+915550000008")))

        val message = world.inbox().single()
        assertEquals(3, message.parties.size)
        assertEquals(
            world.android.thread("+915550000001 +915550000007 +915550000008"),
            message.threadId,
        )
    }
}
