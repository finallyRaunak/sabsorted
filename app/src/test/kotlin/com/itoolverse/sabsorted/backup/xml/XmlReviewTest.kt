// One test for each thing the review found that no test did.

package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.SkipReason
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId

private class Messages(
    private val messages: List<BackupRecord.OfMessage>,
    private val bytes: (Int) -> InputStream? = { null },
    private val failure: Exception? = null,
) : ExportContent {
    override suspend fun count() = messages.size

    override suspend fun messages(each: suspend (BackupRecord.OfMessage, PartBytes) -> Unit): Boolean {
        messages.forEach { each(it, PartBytes(bytes)) }
        failure?.let { throw it }
        return true
    }
}

private fun written(
    content: ExportContent,
    limits: XmlLimits = XmlLimits(),
): Pair<String, ExportEnd> {
    val out = ByteArrayOutputStream()
    val end = runBlocking { XmlExporter(content, { 0 }, ZoneId.of("UTC"), limits).write(out) }
    return out.toString("UTF-8") to end
}

private fun withParts(
    vararg parts: FilePart,
    moreLeftOut: Int? = null,
) = BackupRecord.Mms(1, date = 5, box = FileBox.INBOX, read = true, parts = parts.toList(), moreLeftOut = moreLeftOut)

class XmlReviewTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun aDamagedFileStillCountsWhatWasSkipped() {
        val got = read("$HEADER<smses>${sms(extra = "type=\"1\"")}${sms()}<", folder.root)
        assertEquals(mapOf(SkipReason.NO_DATE to 1), (got.end as ReadEnd.Damaged).skipped)
    }

    @Test
    fun theRootStaysOpenWhenTheContentFails() {
        val long = List(100) { BackupRecord.Sms(1, body = "x".repeat(200), date = 5, box = FileBox.INBOX, read = true) }
        val (xml, end) = written(Messages(long, failure = IOException("store")))
        assertEquals(ExportProblem.UNREADABLE_CONTENT, (end as ExportEnd.Failed).problem)
        assertFalse(xml.contains("</smses>"))
    }

    @Test
    fun aCancelInTheMiddleOfAnAttachmentGivesNoFurtherPiece() {
        val xml = smses(mms(dataPart(base64(bytes(200_000)))))
        var chunks = 0
        runBlocking {
            launch {
                XmlSource({ xml.byteInputStream() }, folder.root).each {
                    if (it is BackupRecord.Chunk) {
                        chunks++
                        currentCoroutineContext().cancel()
                    }
                }
            }.join()
        }
        assertEquals(1, chunks)
    }

    @Test
    fun entriesThatWereOnlyCountedAreAmongTheLeftOut() {
        val (_, end) = written(Messages(listOf(withParts(moreLeftOut = 3))))
        assertEquals(3, (end as ExportEnd.Done).leftOutParts)
    }

    @Test
    fun anAttachmentGoneAtTheSecondOpeningFailsTheExport() {
        var opened = 0
        val bytes = { _: Int -> if (opened++ == 0) bytes(3).inputStream() else null }
        val (xml, end) = written(Messages(listOf(withParts(FilePart(0, "a/b", size = 3))), bytes))
        assertEquals(ExportProblem.UNREADABLE_CONTENT, (end as ExportEnd.Failed).problem)
        assertFalse(xml.contains("</smses>"))
    }

    @Test
    fun theSizeLimitEndsWithItsElement() {
        val limits = XmlLimits(elementChars = 500)
        val between = "<!-- ${"c".repeat(2_000)} -->" + " ".repeat(2_000)
        val got = read(smses(sms("one"), between, sms("two")), folder.root, limits)
        assertEquals(listOf("one", "two"), got.sms.map { it.body })
    }

    @Test
    fun anAttachmentThatMayNotBeReadIsLeftOut() {
        val (_, end) = written(Messages(listOf(withParts(FilePart(0, "a/b", size = 3))), { throw SecurityException() }))
        assertEquals(1, (end as ExportEnd.Done).leftOutParts)
    }

    @Test
    fun aSecondReadingOfAChangedFileIsRefused() {
        var content = smses(sms("one"))
        val source = XmlSource({ content.byteInputStream() }, folder.root)
        source.readAll()
        content = smses(sms("two"))
        val thrown = assertThrows(BackupFileException::class.java) { source.readAll() }
        assertEquals(FileProblem.DAMAGED, thrown.problem)
    }

    @Test
    fun anUnknownKindOfAddressIsNotTakenAsAnyKnownOne() {
        val got = read(smses(mms(textPart("a"), addr("+15550100", 137) + addr("+15550101", 99))), folder.root)
        assertEquals(
            listOf("+15550100"),
            got.mms
                .single()
                .addresses
                .map { it.address },
        )
    }

    @Test
    fun aTextWithEmptyDataKeepsItsText() {
        val part = "<part ct=\"text/plain\" text=\"words\" data=\"\" />"
        val one =
            read(smses(mms(part)), folder.root)
                .mms
                .single()
                .parts
                .single()
        assertEquals("words", one.text)
        assertEquals(null, one.size)
    }

    @Test
    fun whatXmlCannotHoldIsReplacedOnImport() {
        val got = read(smses(sms("a&#0;b&#55357;c&#12;d&#xFFFE;e&#x1F600;\tf")), folder.root)
        assertEquals("a\uFFFDb\uFFFDc\uFFFDd\uFFFDe\uD83D\uDE00\tf", got.sms.single().body)
    }

    @Test
    fun oneFunctionSaysWhatAFileKeeps() {
        assertEquals("a\uFFFD\uFFFD\t\n\r\uD83D\uDE00\uFFFD", asXmlKeeps("a\u0000\uDC00\t\n\r\uD83D\uDE00\uD800"))
        val fine = "plain \uD83D\uDE00"
        assertSame(fine, asXmlKeeps(fine))
    }

    @Test
    fun aHalfEmojiInALongTextIsCounted() {
        val limits = XmlLimits(keptChars = 100)
        val part = FilePart(0, "text/plain", text = "x".repeat(200) + "\uD800")
        val (xml, end) = written(Messages(listOf(withParts(part))), limits)
        assertEquals(1, (end as ExportEnd.Done).changedMessages)
        val back = read(xml, folder.root, limits)
        assertEquals("x".repeat(200) + "\uFFFD", String(back.content(1, 0)))
    }

    @Test
    fun aStreamThatFailsToCloseChangesNothing() {
        val xml = smses(sms())
        val source =
            XmlSource({
                object : FilterInputStream(xml.byteInputStream()) {
                    override fun close(): Unit = throw IOException("provider")
                }
            }, folder.root)
        assertTrue(source.readAll().end is ReadEnd.Complete)
        assertEquals(32, XmlSource({ xml.byteInputStream() }, folder.root).id.size)
    }

    @Test
    fun theDeclarationIsReadHoweverItIsSpaced() {
        val latin = "<?xml\nversion='1.0' encoding='ISO-8859-1'?><smses/>"
        assertRefused(FileProblem.NOT_A_BACKUP, latin, folder.root)
        val utf8 = "<?xml\tversion='1.0' encoding='utf8'?><smses/>"
        assertTrue(read(utf8, folder.root).end is ReadEnd.Complete)
    }
}
