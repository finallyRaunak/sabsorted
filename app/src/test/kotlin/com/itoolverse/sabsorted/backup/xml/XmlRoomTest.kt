package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.SkipReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterInputStream

private const val PART = 20_000

class XmlRoomTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val big = dataPart(base64(bytes(PART)))

    private fun File.held() = listFiles().orEmpty().sumOf { it.length() }

    /** The most that was on disk at any time while [xml] was read. */
    private fun mostOnDisk(
        xml: String,
        limits: XmlLimits,
    ): Long {
        val scratch = folder.newFolder()
        var most = 0L
        val source =
            XmlSource({
                object : FilterInputStream(xml.byteInputStream()) {
                    override fun read(
                        b: ByteArray,
                        off: Int,
                        len: Int,
                    ): Int {
                        most = maxOf(most, scratch.held())
                        return super.read(b, off, minOf(len, 1_000))
                    }
                }
            }, scratch, limits)
        source.readAll()
        return most
    }

    @Test
    fun aMessageThatWillNotBeGivenTakesNoMoreRoom() {
        val limits = XmlLimits(partsWithContent = 2, keptChars = 500)
        val bad = dataPart("!" + base64(bytes(PART)))
        val afterBad = mostOnDisk(smses(mms(bad + big.repeat(20))), limits)
        assertTrue("$afterBad", afterBad <= PART)
        val afterLongText = mostOnDisk(smses(mms(textPart("x".repeat(600)) + big.repeat(20))), limits)
        assertTrue("$afterLongText", afterLongText <= PART)
        val badOnes = mostOnDisk(smses(mms(bad.repeat(20))), limits)
        assertTrue("$badOnes", badOnes <= PART)
    }

    @Test
    fun aRepeatedDataAttributeTakesTheRoomOfOne() {
        val data = " data=\"${base64(bytes(PART))}\""
        val part = "<part ct=\"image/jpeg\"${data.repeat(20)} />"
        val most = mostOnDisk(smses(mms(part)), XmlLimits())
        assertTrue("$most", most <= PART)
    }

    @Test
    fun theFileIsEmptiedBetweenMessages() {
        val scratch = folder.newFolder()
        val xml = smses(mms(big), mms(dataPart(base64(bytes(5)))))
        val sizes = mutableListOf<Long>()
        runBlocking {
            XmlSource({ xml.byteInputStream() }, scratch).each { if (it is BackupRecord.Chunk) sizes += scratch.held() }
        }
        assertEquals(listOf(PART.toLong(), 5L), sizes)
    }

    @Test
    fun theReadingStopsBeforeTheRoomThatMustStayFree() {
        val scratch = folder.newFolder()
        var most = 0L
        val source =
            XmlSource({ smses(sms("first"), mms(big + big)).byteInputStream() }, scratch, room = { more ->
                val fits = scratch.held() + more <= PART + PART / 2
                if (fits) most = maxOf(most, scratch.held() + more)
                fits
            })
        val records = mutableListOf<BackupRecord>()
        val thrown = assertThrows(BackupFileException::class.java) { runBlocking { source.each { records += it } } }
        assertEquals(FileProblem.NO_ROOM, thrown.problem)
        assertEquals(1, records.filterIsInstance<BackupRecord.OfMessage>().size)
        assertTrue("$most", most in 1..PART + PART / 2)
        assertTrue(scratch.list().orEmpty().isEmpty())
    }

    @Test
    fun dataOverTheElementLimitIsThrownAwayAndTheRestIsRead() {
        val limits = XmlLimits(elementChars = 2_000)
        val tail = big.replace(" />", " cid=\"after\" />")
        val got = read(smses(mms(textPart("kept") + tail), sms("next")), folder.root, limits)
        val parts = got.mms.single().parts
        assertEquals(listOf(false, true), parts.map { it.leftOut })
        assertEquals(PART.toLong(), parts[1].size)
        assertEquals(listOf("next"), got.sms.map { it.body })
        assertTrue(got.records.none { it is BackupRecord.Chunk })
        assertEquals(null, got.skipped[SkipReason.OVER_LIMIT])
    }

    @Test
    fun anyOtherElementOverTheLimitStillRefusesTheFile() {
        val limits = XmlLimits(elementChars = 2_000)
        val long = "x".repeat(3_000)
        val others =
            listOf(
                mms(textPart(long)),
                mms(big.replace(" />", " cid=\"$long\" />")),
                "<mms><parts><other data=\"$long\" /></parts></mms>",
                "<sms data=\"$long\" />",
            )
        for (one in others) assertRefused(FileProblem.OVER_LIMIT, smses(one), folder.root, limits)
    }
}
