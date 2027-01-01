package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.DownloadState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When and whether a message is asked for. */
class DownloadFetchTest {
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
    fun aMessageTheServerNoLongerHasStaysVisibleAndIsNotAskedForAgain() {
        fetched()

        world.answer(refusal())
        assertEquals(DownloadState.MMS_GONE, world.row().state)
        minutes(600)
        world.recover()

        assertEquals(1, world.port.fetches.size)
        assertEquals(1, world.notices().size)
        assertNull(world.work.request)
        world.fetch(world.notices().single().ref, byPerson = true)
        assertEquals(2, world.port.fetches.size)
    }

    @Test
    fun notFoundByHttpIsGoneToo() {
        fetched()

        world.answer(null, isSent = false, http = 404)

        assertEquals(DownloadState.MMS_GONE, world.row().state)
    }

    @Test
    fun anExpiredNoticeStaysVisibleAndIsFetchedOnlyByTap() {
        val notice = world.notice(expiresAtMs = START_MS + MINUTE)
        minutes(5)

        world.recover()

        assertEquals(DownloadState.MMS_EXPIRED, world.row().state)
        assertEquals(1, world.notices().size)
        assertEquals(0, world.port.fetches.size)
        world.fetch(notice, byPerson = true)
        assertEquals(DownloadState.MMS_DOWNLOADING, world.row().state)
    }

    @Test
    fun failedFetchesAreTriedAgainOnAGrowingDelay() {
        fetched()
        listOf(1, 5, 15, 60, 360, 360).forEachIndexed { index, delay ->
            world.answer(null, isSent = false)
            assertEquals(DownloadState.MMS_FAILED, world.row().state)
            assertEquals(PICTURE_WORK, world.work.name)
            assertEquals(delay * MINUTE, world.work.delayMs)
            minutes(delay - 1)
            world.recover()
            assertEquals("too early after $delay", index + 1, world.port.fetches.size)
            minutes(1)
            world.recover()
            assertEquals(index + 2, world.port.fetches.size)
        }
    }

    @Test
    fun theJobWaitsForANetworkWhenWhatIsNextNeedsOne() {
        fetched()
        assertEquals(androidx.work.NetworkType.NOT_REQUIRED, network())

        world.answer(null, isSent = false)

        assertEquals(androidx.work.NetworkType.CONNECTED, network())
    }

    private fun network() =
        world.work.request!!
            .workSpec.constraints.requiredNetworkType

    @Test
    fun aLostResultGoesBackToWaitingAfterTenMinutesOrARestartOfThePhone() {
        fetched()
        minutes(9)
        world.recover()
        assertEquals(1, world.port.fetches.size)

        world.port.boot++
        world.recover()

        assertEquals(2, world.port.fetches.size)
        assertEquals(
            "f",
            world.port.fetches[1]
                .file
                .take(1),
        )
        assertTrue(world.port.fetches[0].file != world.port.fetches[1].file)
    }

    @Test
    fun aResultOfAnOldAttemptDoesNotTouchTheNewOne() {
        fetched()
        val first = world.port.fetches.single()
        minutes(11)
        world.recover()

        world.answer(null, first, isSent = false)

        assertEquals(DownloadState.MMS_DOWNLOADING, world.row().state)
        assertEquals(2, world.port.fetches.size)
    }

    @Test
    fun aSinglePartOfAnOldAttemptWithoutAReportDoesNotCountForTheNewOne() {
        fetched()
        val first = world.port.fetches.single()
        minutes(11)
        world.recover()
        world.files.write(first.file, singlePartMessage("Hel"))

        world.answer(null, isSent = false)

        assertEquals(DownloadState.MMS_FAILED, world.row().state)
        assertEquals(0, world.inbox().size)
    }

    @Test
    fun aWholeMessageOfAGivenUpFetchIsUsedAndTheNewFileIsNotTouched() {
        fetched()
        val first = world.port.fetches.single()
        minutes(11)
        world.recover()

        world.answer(textMessage("Late"), first)

        world.assertDone()
        assertEquals("Late", world.inbox().single().body)
        world.answer(textMessage("Second"))
        assertEquals(1, world.inbox().size)
        assertEquals("Late", world.inbox().single().body)
        assertEquals(emptyList<String>(), world.fileNames().filter { it.startsWith("f") })
    }

    @Test
    fun aLateMessageRefusedByTheStoreLeavesGoneAsItIsAndIsStoredLater() {
        fetched()
        val first = world.port.fetches.single()
        minutes(11)
        world.recover()
        world.answer(refusal())
        world.tables.refusedMessages = 1

        world.answer(textMessage("Late"), first)

        assertEquals(DownloadState.MMS_GONE, world.row().state)
        assertEquals(androidx.work.NetworkType.NOT_REQUIRED, network())
        minutes(1)
        world.recover()
        world.assertDone()
    }

    @Test
    fun aReportedSinglePartOfAnOldAttemptIsTheOneKeptWhenTheStoreRefused() {
        fetched()
        val first = world.port.fetches.single()
        minutes(11)
        world.recover()
        world.files.write(
            world.port.fetches
                .last()
                .file,
            singlePartMessage("Hel"),
        )
        world.tables.refusedMessages = 1
        world.answer(singlePartMessage("Hello"), first)

        world.recover()

        world.assertDone()
        assertEquals("Hello", world.inbox().single().body)
    }

    @Test
    fun anUnreadableFileIsKeptAndDoesNotLoopForEver() {
        world.fetch(world.notice(expiresAtMs = null))
        repeat(6) {
            world.answer(byteArrayOf(1, 2, 3))
            minutes(400)
            world.recover()
        }

        assertEquals(DownloadState.MMS_FAILED, world.row().state)
        assertEquals(3, world.port.fetches.size)
        assertEquals(3, world.fileNames().size)
        assertEquals(1, world.notices().size)
        assertNull(world.work.request)
    }

    @Test
    fun aFileTooLargeOrWithTooManyPartsIsNotRead() {
        fetched()
        world.answer(retrievedMessage(*Array(201) { PLAIN to "a".toByteArray() }))

        assertEquals(DownloadState.MMS_FAILED, world.row().state)
        assertEquals(0, world.inbox().size)

        world.fetch(world.notices().single().ref, byPerson = true)
        world.answer(retrievedMessage(JPEG to ByteArray(9 * 1024 * 1024)))
        assertEquals(DownloadState.MMS_FAILED, world.row().state)
        assertEquals(2, world.fileNames().size)
        assertNull(world.work.request)
    }

    @Test
    fun aLocationThatIsNoWebAddressIsNeverAskedFor() {
        world.notice(location = "content://made-up/1")

        world.recover()

        assertEquals(DownloadState.MMS_FAILED, world.row().state)
        assertEquals(0, world.port.fetches.size)
        assertEquals(1, world.notices().size)
        assertNull(world.work.request)
    }

    @Test
    fun theTransactionIdIsAddedOnlyWhereItIsWanted() {
        val open = "http://mmsc.invalid/m?id="
        assertEquals("${open}T1", fetchAddress(open, "T1", appends = true))
        assertEquals(open, fetchAddress(open, "T1", appends = false))
        assertEquals("${open}7", fetchAddress("${open}7", "T1", appends = true))
        assertEquals(open, fetchAddress(open, null, appends = true))
        assertEquals(open, fetchAddress(open, "", appends = true))
        // Another app completed the stored address already, and the id itself ends in "=".
        assertEquals("${open}VDE=", fetchAddress("${open}VDE=", "VDE=", appends = true))
        assertEquals("${open}VDE=", fetchAddress(open, "VDE=", appends = true))
    }

    @Test
    fun androidIsGivenTheCompletedAddressAndTheStoredOneStays() {
        val open = "http://mmsc.invalid/m?id="
        world.port.appends = true
        val notice = world.notice(transactionId = "T7", location = open, subId = 2)
        world.fetch(notice, byPerson = true)
        world.answer(null, isSent = false)
        world.fetch(notice, byPerson = true)

        assertEquals(listOf("${open}T7", "${open}T7"), world.port.fetches.map { it.location })
        assertEquals(listOf(2, 2), world.port.appendAsks)
        assertEquals(open, world.row().contentLocation)
        val waiting = world.notices().single()
        assertEquals(open, waiting.notice?.contentLocation)
    }

    @Test
    fun aSettingThatCannotBeReadLeavesTheAddressAsItIs() {
        val open = "http://mmsc.invalid/m?id="
        world.port.configThrows = true
        world.fetch(world.notice(location = open), byPerson = true)

        assertEquals(listOf(open), world.port.fetches.map { it.location })
    }

    @Test
    fun aCallThatThrowsIsAFailureToTryAgain() {
        world.notice()
        world.port.throws = true

        world.recover()

        assertEquals(DownloadState.MMS_FAILED, world.row().state)
        assertEquals(MINUTE, world.work.delayMs)
    }

    @Test
    fun withAutomaticDownloadOffOrWhileRoamingItWaitsAndByHandWorks() {
        val notice = world.notice()
        world.choices = DownloadChoices(isAutomatic = false, isAllowedRoaming = true)
        world.fetch(notice)
        world.recover()
        world.choices = DownloadChoices(isAutomatic = true, isAllowedRoaming = false)
        world.port.roaming = true
        world.fetch(notice)
        world.recover()
        world.choices = null
        world.port.roaming = false
        world.recover()

        assertEquals(DownloadState.MMS_WAITING, world.row().state)
        assertEquals(0, world.port.fetches.size)
        assertNull(world.work.request)
        world.port.roaming = true
        world.fetch(notice, byPerson = true)
        assertEquals(1, world.port.fetches.size)
    }

    @Test
    fun roamingWithLeaveToDownloadFetches() {
        world.port.roaming = true
        world.choices = DownloadChoices(isAutomatic = true, isAllowedRoaming = true)

        fetched()

        assertEquals(1, world.port.fetches.size)
    }

    @Test
    fun withoutTheRoleNothingIsFetchedWrittenOrRemovedAndItGoesOnAfter() {
        val notice = world.notice()
        world.phone.ready = false
        world.fetch(notice, byPerson = true)
        assertEquals(0, world.port.fetches.size)
        world.phone.ready = true
        world.fetch(notice)
        world.phone.ready = false

        world.answer(singlePartMessage("Hello"))
        world.recover()
        assertNull(world.work.request)
        world.phone.ready = true
        assertEquals(1, world.all().size)
        assertEquals(1, world.fileNames().size)
        minutes(30)
        world.recover()

        world.assertDone()
        assertEquals(1, world.port.fetches.size)
    }

    @Test
    fun aNoticeWithNoOperationGetsOneAtTheNextStart() {
        world.notice("T1")
        world.notice("T2", location = "http://mmsc.invalid/2")

        world.recover()

        assertEquals(2, world.port.fetches.size)
        assertEquals(2, world.rows().size)
    }

    @Test
    fun noOperationIsMadeForANoticeBeingDeleted() {
        val notice = world.notice()
        world.deleting = setOf(notice.id)

        world.recover()

        assertEquals(0, world.rows().size)
    }

    @Test
    fun aNoticeGoneWithAWholeFileStillGivesTheMessageAndWithoutOneIsForgotten() {
        fetched()
        world.tables.delete("m_type=130", emptyList())
        world.files.write(
            world.port.fetches
                .single()
                .file,
            textMessage("Hello"),
        )
        world.recover()
        world.assertDone()

        val second = world.notice("T2")
        world.fetch(second)
        world.tables.delete("_id=${second.id}", emptyList())
        minutes(11)
        world.recover()

        assertEquals(1, world.rows().size)
        assertEquals(1, world.inbox().size)
    }
}
