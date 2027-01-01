package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.xml.ExportEnd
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
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset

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

    @Test
    fun `an export that could not read everything is not closed as whole`() {
        store.add(storedSms())
        store.failNext = 100

        val end = runBlocking { XmlExporter(export, { 0 }, ZoneOffset.UTC).write(ByteArrayOutputStream()) }

        assertTrue(end is ExportEnd.Failed)
    }
}
