package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.NewSms
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class StoredHeldFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val disk = FullDisk()
    private val reservePath by lazy { File(folder.root, "reserve") }
    private val reserve by lazy { ReserveFile(reservePath).also { it.prepare() } }
    private val ids = AtomicInteger()

    private fun held() =
        StoredHeldFiles(File(folder.root, "incoming_hold"), reserve, appVersion = 7, files = disk) {
            "id${ids.incrementAndGet()}"
        }

    private fun message(
        body: String,
        at: Long = NOW,
    ) = HeldMessage.Sms(NewSms(SENDER, body, at, null, null))

    private fun bodies() = held().list().map { (it.message as HeldMessage.Sms).sms.body }

    @Test
    fun aFileThatCannotBeReadMakesTheListNotWhole() {
        held().hold(message("kept"))
        assertTrue(held().isListWhole())

        // A folder in the place of a file throws when it is read.
        File(folder.root, "incoming_hold/broken.held").mkdirs()

        assertEquals(listOf("kept"), bodies())
        assertFalse(held().isListWhole())
    }

    @Test
    fun aDamagedFileMakesTheListNotWhole() {
        held().hold(message("kept"))
        File(folder.root, "incoming_hold/torn.held").writeText("12\nhalf")

        assertFalse(held().isListWhole())
    }

    @Test
    fun everyKindComesBackAsItWas() {
        val halfPair = "a\uD83D"
        held().hold(HeldMessage.Sms(NewSms(null, halfPair, NOW, NOW - 5, 2)))
        held().hold(HeldMessage.RawSms(listOf(byteArrayOf(1, 2), byteArrayOf()), "3gpp2", null, NOW + 1))
        held().hold(HeldMessage.Notice(byteArrayOf(9), isReadable = false, subId = 1, arrivedAtMs = NOW + 2))

        val (first, second, third) = held().list()

        val sms = (first.message as HeldMessage.Sms).sms
        assertNull(sms.sender)
        assertEquals(halfPair, sms.body)
        assertEquals(listOf(NOW, NOW - 5, 2L), listOf(sms.arrivedAtMs, sms.sentAtMs, sms.subId?.toLong()))
        val raw = second.message as HeldMessage.RawSms
        assertArrayEquals(byteArrayOf(1, 2), raw.pdus[0])
        assertEquals("3gpp2", raw.format)
        val notice = third.message as HeldMessage.Notice
        assertFalse(notice.isReadable)
        assertArrayEquals(byteArrayOf(9), notice.bytes)
        assertEquals(7L, third.appVersion)
    }

    @Test
    fun marksAreKeptInAFileAndInTheReserve() {
        val inFile = held().hold(message("file", NOW))!!
        disk.isFull = true
        val inReserve = held().hold(message("reserve", NOW + 1))!!
        disk.isFull = false

        listOf(inFile, inReserve).forEach {
            assertTrue(held().markTried(it))
            assertTrue(held().markAlerted(it, true))
        }
        assertTrue(held().list().all { it.isTried && it.isAlerted })

        listOf(inFile, inReserve).forEach { held().markAlerted(it, false) }
        assertTrue(held().list().all { it.isTried && !it.isAlerted })
        assertEquals(listOf("file", "reserve"), bodies())
    }

    @Test
    fun aMarkThatCannotBeWrittenLeavesTheMessage() {
        val id = held().hold(message("hello"))!!
        disk.isFull = true

        assertFalse(held().markTried(id))
        assertEquals(listOf("hello"), bodies())
    }

    @Test
    fun aDeletedMessageIsGoneAndItsPlaceIsFree() {
        val inFile = held().hold(message("file", NOW))!!
        disk.isFull = true
        val inReserve = held().hold(message("reserve", NOW + 1))!!

        assertTrue(held().delete(inFile))
        assertTrue(held().delete(inReserve))

        assertEquals(emptyList<String>(), bodies())
        assertFalse(held().markAlerted(inFile, true))
        assertArrayEquals(ByteArray(256 * 1024), reservePath.readBytes())
    }

    @Test
    fun theReserveKeepsItsSizeAndTakesALongMessageInSeveralPlaces() {
        disk.isFull = true
        assertEquals(256L * 1024, reservePath.also { reserve }.length())
        val long = "x".repeat(10_000)

        assertNotNull(held().hold(message(long, NOW)))
        assertNotNull(held().hold(message("short", NOW + 1)))
        reserve.prepare()

        assertEquals(listOf(long, "short"), bodies())
        assertEquals(256L * 1024, reservePath.length())
    }

    @Test
    fun aHalfWrittenPlaceIsNotReadAndIsUsedAgain() {
        disk.isFull = true
        held().hold(message("half"))
        RandomAccessFile(reservePath, "rw").use {
            it.seek(60)
            it.write(0x7f)
        }

        assertEquals(emptyList<String>(), bodies())
        held().hold(message("whole"))
        assertEquals(listOf("whole"), bodies())
    }

    @Test
    fun withoutAReserveOrRoomNothingIsKept() {
        disk.isFull = true
        val none = ReserveFile(File(folder.root, "not-made"))

        assertNull(StoredHeldFiles(File(folder.root, "incoming_hold"), none, 7, disk).hold(message("hello")))
    }

    @Test
    fun whatIsKeptBesideARowIsNeverListed() {
        val ref = MessageRef(MessageKind.SMS, 4)

        assertTrue(held().keepBeside(ref, NOW, HeldMessage.RawSms(listOf(byteArrayOf(1)), "3gpp", 1, NOW)))

        assertTrue(held().isPartMissing(ref, NOW))
        assertFalse(held().isPartMissing(ref, NOW + 1))
        assertEquals(emptyList<String>(), bodies())
    }

    @Test
    fun aDamagedFileIsLeftWhereItIs() {
        val id = held().hold(message("hello"))!!
        val file = File(folder.root, "incoming_hold/$id.held")
        file.writeText(file.readText().dropLast(4))

        assertEquals(emptyList<String>(), bodies())
        assertTrue(file.exists())
    }

    @Test
    fun aReserveThatCannotBeReadIsNeitherWrittenOverNorSaidToBeFree() {
        var isUnreadable = false
        val flaky =
            ReserveFile(reservePath, read = { if (isUnreadable) throw IOException("read") else it.readBytes() })
        flaky.prepare()
        assertTrue(flaky.put("first", byteArrayOf(1)))
        isUnreadable = true

        assertFalse(flaky.put("second", byteArrayOf(2)))
        assertFalse(flaky.free("first"))
        assertFalse(flaky.setFlag("first", 1, true))
        assertTrue(flaky.entries().isEmpty())

        isUnreadable = false
        assertEquals(listOf("first"), flaky.entries().map { it.id })
    }

    @Test
    fun aFileWhoseFolderIsNotConfirmedIsKeptWhenTheReserveCannotTakeIt() {
        held().hold(message("first"))
        disk.isFolderUnconfirmed = true
        val none = ReserveFile(File(folder.root, "not-made"))

        val id =
            StoredHeldFiles(File(folder.root, "incoming_hold"), none, 7, disk) { "second" }
                .hold(message("second", NOW + 1))

        assertEquals("second", id)
        assertEquals(listOf("first", "second"), bodies())
    }

    @Test
    fun aFileWhoseFolderIsNotConfirmedGivesWayToTheReserve() {
        held().hold(message("first"))
        disk.isFolderUnconfirmed = true

        assertNotNull(held().hold(message("second", NOW + 1)))

        assertEquals(listOf("first", "second"), bodies())
        assertEquals(1, File(folder.root, "incoming_hold").list().orEmpty().size)
    }

    @Test
    fun whatWasKeptBesideARowCanBeRemoved() {
        val ref = MessageRef(MessageKind.SMS, 4)
        held().keepBeside(ref, NOW, HeldMessage.RawSms(listOf(byteArrayOf(1)), "3gpp", 1, NOW))

        assertTrue(held().deleteBeside(ref, NOW))
        assertTrue(held().deleteBeside(ref, NOW))

        assertFalse(held().isPartMissing(ref, NOW))
    }

    @Test
    fun fortyMessagesHeldAtOnceOnAFullDiskAreAllThere() {
        disk.isFull = true
        val files = held()
        val together = CyclicBarrier(40)
        val expected = (10 until 50).map { "message $it" }

        val threads =
            expected.mapIndexed { index, body ->
                thread {
                    together.await()
                    files.hold(message(body, NOW + index))
                }
            }
        threads.forEach { it.join() }

        assertEquals(expected, bodies())
    }

    @Test
    fun aMessageInAFileAndInTheReserveIsListedOnceAndBothAreMarked() {
        val twice = { StoredHeldFiles(File(folder.root, "incoming_hold"), reserve, 7, disk) { "same" } }
        disk.isFull = true
        twice().hold(message("hello"))
        disk.isFull = false
        twice().hold(message("hello"))

        assertEquals(listOf("hello"), bodies())
        assertTrue(held().markTried("same"))
        assertTrue(held().markAlerted("same", true))
        assertTrue(held().list().single().let { it.isTried && it.isAlerted })

        // The copy in the reserve, as it is found when the file is gone.
        assertTrue(File(folder.root, "incoming_hold/same.held").delete())
        assertTrue(held().list().single().let { it.isTried && it.isAlerted })
    }

    @Test
    fun aNewFolderThatIsNotConfirmedSendsToTheReserveUntilItsParentIsSynced() {
        disk.unconfirmed = folder.root
        val files = { File(folder.root, "incoming_hold").list().orEmpty().size }

        assertNotNull(held().hold(message("first", NOW)))
        assertNotNull(held().hold(message("second", NOW + 1)))
        assertEquals(0, files())

        disk.unconfirmed = null
        assertNotNull(held().hold(message("third", NOW + 2)))
        assertEquals(1, files())
        assertEquals(listOf("first", "second", "third"), bodies())
    }

    @Test
    fun aRawCopyIsToldFromAMessageThatCouldNotBeRead() {
        val held = held()
        held.hold(HeldMessage.RawSms(listOf(byteArrayOf(1)), "3gpp", 1, NOW))
        held.hold(HeldMessage.RawSms(listOf(byteArrayOf(2)), "3gpp", 1, NOW + 1, isCopy = true))

        assertEquals(listOf(false, true), held.list().map { (it.message as HeldMessage.RawSms).isCopy })
    }

    @Test
    fun theMarkOfAMessageInTheStoreStays() {
        val id = held().hold(HeldMessage.RawSms(listOf(byteArrayOf(1)), "3gpp", 1, NOW))!!
        assertFalse(held().list().single().isStored)

        assertTrue(held().markStored(id))

        assertTrue(held().list().single().isStored)
        assertFalse(held().list().single().isTried)
    }
}
