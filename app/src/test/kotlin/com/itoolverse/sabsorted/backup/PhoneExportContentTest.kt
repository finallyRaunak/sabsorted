package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.xml.ExportContent
import com.itoolverse.sabsorted.backup.xml.ExportEnd
import com.itoolverse.sabsorted.backup.xml.ExportProblem
import com.itoolverse.sabsorted.backup.xml.XmlExporter
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.PictureNotice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset
import javax.xml.parsers.DocumentBuilderFactory

class PhoneExportContentTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val store = FakeMessageStore()
    private val reading = BrokenStore(store)
    private val content = FakeContent()

    private val export by lazy {
        PhoneExportContent(reading, content, FakeUnsent(), { OwnNumbers() }, folder.root.resolve("xml-spool"))
    }

    @Test
    fun `what is exported is read back as it was`() {
        val picture = ByteArray(200_000) { (it % 251).toByte() }
        val long = "made-up ".repeat(50_000)
        store.add(storedSms(id = 1, body = "Made-up <one> & \"two\""))
        store.add(storedSms(id = 2, box = MessageBox.SENT, body = "Made-up reply"))
        store.add(storedSms(id = 3, box = MessageBox.DRAFT))
        content.plainPart(1, 1)
        store.add(storedMms(id = 1, parts = listOf(content.filePart(1, 0, picture), textPart(1, long))))
        store.add(storedMms(id = 2, parts = emptyList(), notice = PictureNotice("t", "made-up", 10)))
        content.noticeIds = listOf(2)
        val out = ByteArrayOutputStream()

        val end = runBlocking { XmlExporter(export, { 0 }, ZoneOffset.UTC).write(out) } as ExportEnd.Done

        assertEquals(3, end.messages)
        assertEquals(0, end.leftOutParts)
        assertEquals(3, runBlocking { export.count() })
        val records = mutableListOf<BackupRecord>()
        val source = XmlSource({ out.toByteArray().inputStream() }, folder.newFolder("scratch"))
        runBlocking { source.each { records += it } }
        assertEquals(
            listOf("Made-up <one> & \"two\"", "Made-up reply"),
            records.filterIsInstance<BackupRecord.Sms>().map { it.body },
        )
        val mms = records.filterIsInstance<BackupRecord.Mms>().single()

        fun bytesOf(part: Int) =
            records
                .filterIsInstance<BackupRecord.Chunk>()
                .filter { it.part == part }
                .fold(ByteArray(0)) { all, chunk -> all + chunk.bytes }
        assertArrayEquals(picture, bytesOf(0))
        assertEquals(long, mms.parts[1].text ?: bytesOf(1).decodeToString())
    }

    @Test
    fun `an empty text part is an empty text, not a missing one`() {
        content.plainPart(1, 0)
        store.add(storedMms(parts = listOf(textPart(0, ""))))
        val out = ByteArrayOutputStream()

        val end = runBlocking { XmlExporter(export, { 0 }, ZoneOffset.UTC).write(out) } as ExportEnd.Done

        assertEquals(0, end.leftOutParts)
        val records = mutableListOf<BackupRecord>()
        val source = XmlSource({ out.toByteArray().inputStream() }, folder.newFolder("scratch"))
        runBlocking { source.each { records += it } }
        val part =
            records
                .filterIsInstance<BackupRecord.Mms>()
                .single()
                .parts
                .single()
        assertFalse(part.leftOut)
    }

    @Test
    fun `what the export is without is given to its caller`() {
        content.plainPart(1, 0)
        store.add(storedMms())
        store.add(storedMms(id = 2, parts = emptyList(), notice = PictureNotice("t", "made-up", 10)))
        content.noticeIds = listOf(2)
        reading.broken += MessageRef(MessageKind.MMS, 1)

        runBlocking { XmlExporter(export, { 0 }, ZoneOffset.UTC).write(ByteArrayOutputStream()) }

        assertEquals(1, export.without.unreadable)
        assertEquals(1, export.without.notDownloaded)
    }

    private class Exported(
        val xml: String,
        val end: ExportEnd,
    ) {
        private val root =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(xml.byteInputStream())
                .documentElement

        /** As another program counts them, not by our own reader. */
        val elements get() = (0 until root.childNodes.length).count { root.childNodes.item(it) is Element }
        val stated get() = root.getAttribute("count").toInt()
    }

    /** [between] runs after the counting and before the first message is written. */
    private fun exported(between: () -> Unit = {}): Exported {
        val changed =
            object : ExportContent by export {
                override suspend fun count() = export.count().also { between() }
            }
        val out = ByteArrayOutputStream()
        val end = runBlocking { XmlExporter(changed, { 0 }, ZoneOffset.UTC).write(out) }
        return Exported(out.toString("UTF-8"), end)
    }

    @Test
    fun `a picture the store never gives is not in the count`() {
        store.add(storedSms())
        content.plainPart(1, 0)
        store.add(storedMms())
        reading.broken += MessageRef(MessageKind.MMS, 1)

        val got = exported()

        assertEquals(1, got.elements)
        assertEquals(1, got.stated)
        assertEquals(1, (got.end as ExportEnd.Done).messages)
    }

    @Test
    fun `a message that arrives between the count and the writing waits for the next export`() {
        store.add(storedSms(id = 1))

        val got = exported { store.add(storedSms(id = 2)) }

        assertEquals(1, got.elements)
        assertEquals(1, got.stated)
        assertTrue(got.end is ExportEnd.Done)
    }

    @Test
    fun `a message removed between the count and the writing ends the export as not whole`() {
        store.add(storedSms(id = 1))
        store.add(storedSms(id = 2))

        val out = ByteArrayOutputStream()
        val changed =
            object : ExportContent by export {
                override suspend fun count() = export.count().also { store.remove(MessageRef(MessageKind.SMS, 2)) }
            }
        val end = runBlocking { XmlExporter(changed, { 0 }, ZoneOffset.UTC).write(out) }

        assertEquals(ExportProblem.COUNT_CHANGED, (end as ExportEnd.Failed).problem)
        assertFalse("</smses>" in out.toString("UTF-8"))
    }

    @Test
    fun `a count the store does not answer fails the export`() {
        store.add(storedSms())
        store.failNext = 1

        val out = ByteArrayOutputStream()
        val end = runBlocking { XmlExporter(export, { 0 }, ZoneOffset.UTC).write(out) }

        assertEquals(ExportProblem.UNREADABLE_CONTENT, (end as ExportEnd.Failed).problem)
        assertEquals(0, out.size())
    }

    @Test
    fun `an export that could not read everything is not closed as whole`() {
        store.add(storedSms())
        store.failNext = 100

        val end = runBlocking { XmlExporter(export, { 0 }, ZoneOffset.UTC).write(ByteArrayOutputStream()) }

        assertTrue(end is ExportEnd.Failed)
    }
}
