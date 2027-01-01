package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileParty
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.backup.file.ReadEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory

private class Content(
    private val messages: List<BackupRecord.OfMessage>,
    private val bytes: (Int) -> InputStream? = { null },
    private val whole: Boolean = true,
) : ExportContent {
    override suspend fun count() = messages.size

    override suspend fun messages(each: suspend (BackupRecord.OfMessage, PartBytes) -> Unit): Boolean {
        messages.forEach { each(it, PartBytes(bytes)) }
        return whole
    }
}

private class Exported(
    val xml: String,
    val end: ExportEnd,
)

private fun export(
    content: ExportContent,
    limits: XmlLimits = XmlLimits(),
): Exported {
    val out = ByteArrayOutputStream()
    val end = runBlocking { XmlExporter(content, { 1798459200000L }, ZoneId.of("UTC"), limits).write(out) }
    return Exported(out.toString("UTF-8"), end)
}

private fun text(
    body: String,
    address: String? = "+915550000001",
    box: FileBox = FileBox.INBOX,
) = BackupRecord.Sms(n = 1, address = address, body = body, date = 1798455600123L, box = box, read = true)

private fun picture(parts: List<FilePart>) =
    BackupRecord.Mms(
        n = 2,
        addresses = listOf(FileParty("from", "+14155550100"), FileParty("to", "insert-address-token")),
        date = 1798455660000L,
        dateSent = 1798455659000L,
        box = FileBox.INBOX,
        read = false,
        subject = "फोटो <&\"> \uD83D\uDE00",
        parts = parts,
    )

class XmlExportTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun back(
        xml: String,
        limits: XmlLimits = XmlLimits(),
    ) = read(xml, folder.root, limits)

    /** Another reader, to show the file is well formed. */
    private fun parses(xml: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())

    @Test
    fun anSmsComesBackAsItWas() {
        val bodies =
            listOf("a\tb\nc\r\nd", "\uD83D\uDE00 नमस्ते <&\"'>", "null", "", "  spaced  ", "\u0085\u2028\u007F")
        val out = export(Content(bodies.map { text(it) }))
        assertEquals(bodies, back(out.xml).sms.map { it.body })
        parses(out.xml)
        assertEquals(6, (out.end as ExportEnd.Done).messages)
        assertEquals(0, (out.end as ExportEnd.Done).changedMessages)
    }

    @Test
    fun sendersDatesAndBoxesComeBack() {
        val senders = listOf(null, "", "null", "AX-EXMPLE-S", "+447700900123")
        val sent =
            BackupRecord.Sms(
                n = 9,
                address = "+1",
                body = "x",
                date = 10,
                dateSent = 7,
                box = FileBox.SENT,
                read = false,
            )
        val got = back(export(Content(senders.map { text("x", it) } + sent + text("x", box = FileBox.FAILED))).xml)
        assertEquals(
            listOf(null, null, "null", "AX-EXMPLE-S", "+447700900123"),
            got.sms.take(senders.size).map { it.address },
        )
        val back = got.sms[senders.size]
        assertEquals(listOf<Any?>(10L, 7L, FileBox.SENT, false), listOf(back.date, back.dateSent, back.box, back.read))
        assertEquals(FileBox.FAILED, got.sms.last().box)
    }

    @Test
    fun theLayoutIsTheCommonOne() {
        val waiting = text("x", box = FileBox.FAILED)
        val xml = export(Content(listOf(waiting, picture(emptyList())))).xml
        assertTrue(xml.startsWith("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>"))
        assertTrue(xml.trimEnd().endsWith("</smses>"))
        val document = parses(xml)
        assertEquals("2", document.documentElement.getAttribute("count"))
        val one = document.getElementsByTagName("sms").item(0).attributes
        val names =
            listOf("protocol", "type", "subject", "toa", "sc_toa", "service_center", "status", "date_sent", "sub_id")
        assertEquals(
            listOf("0", "5", "null", "null", "null", "null", "-1", "0", "-1"),
            names.map { one.getNamedItem(it).nodeValue },
        )
        assertEquals("28 Dec 2026 11:00:00 AM", one.getNamedItem("readable_date").nodeValue)
        val two = document.getElementsByTagName("mms").item(0).attributes
        assertEquals("132", two.getNamedItem("m_type").nodeValue)
        assertEquals("1798455660000", two.getNamedItem("date").nodeValue)
        assertEquals("+14155550100", two.getNamedItem("address").nodeValue)
    }

    @Test
    fun aPictureMessageComesBackAsItWas() {
        val image = bytes(150_001)
        val parts =
            listOf(
                FilePart(0, "application/smil", text = "<smil><body/></smil>"),
                FilePart(1, "text/plain", text = "बगीचा \uD83D\uDE00"),
                FilePart(2, "image/jpeg", name = "../a \"b\".jpg", size = image.size.toLong()),
                FilePart(3, "audio/amr", size = 0),
            )
        val out =
            export(
                Content(listOf(picture(parts)), {
                    ByteArrayInputStream(
                        if (it ==
                            2
                        ) {
                            image
                        } else {
                            ByteArray(0)
                        },
                    )
                }),
            )
        parses(out.xml)
        val got = back(out.xml)
        val one = got.mms.single()
        assertEquals("फोटो <&\"> \uD83D\uDE00", one.subject)
        assertEquals(1798455659000L, one.dateSent)
        assertEquals(false, one.read)
        assertEquals(
            listOf("from" to "+14155550100", "to" to "insert-address-token"),
            one.addresses.map {
                it.role to
                    it.address
            },
        )
        assertEquals(parts.map { it.type }, one.parts.map { it.type })
        assertEquals(parts.map { it.text }, one.parts.map { it.text })
        assertEquals(parts.map { it.name }, one.parts.map { it.name })
        assertEquals(parts.map { it.size }, one.parts.map { it.size })
        assertArrayEquals(image, got.content(1, 2))
    }

    @Test
    fun dataThatSpellsNullStaysData() {
        val three =
            java.util.Base64
                .getDecoder()
                .decode("null")
        val out = export(Content(listOf(picture(listOf(FilePart(0, "a/b", size = 3)))), { three.inputStream() }))
        assertArrayEquals(three, back(out.xml).content(1, 0))
    }

    @Test
    fun aLongTextPartGoesAsDataSoThatItCanBeReadAgain() {
        val limits = XmlLimits(keptChars = 1_000)
        val long = "é".repeat(2_000)
        val out = export(Content(listOf(picture(listOf(FilePart(0, "text/plain", text = long))))), limits)
        val got = back(out.xml, limits)
        assertEquals(long, String(got.content(1, 0)))
    }

    @Test
    fun partsThatCannotGoAreKeptAsEntriesAndCounted() {
        val limits = XmlLimits(attachmentBytes = 10, partsWithContent = 1)
        val dies =
            object : InputStream() {
                override fun read(): Int = throw IOException("broken")
            }
        val sizes = listOf(3, 11, 3, 3, 3)
        val parts = sizes.mapIndexed { i, size -> FilePart(i, "image/png", size = size.toLong()) }
        val left = FilePart(5, "video/mp4", size = 99, leftOut = true)
        val message = picture(parts + left)
        val out =
            export(
                Content(listOf(message), {
                    when (it) {
                        0 -> null
                        2 -> dies
                        else -> bytes(sizes[it]).inputStream()
                    }
                }),
                limits,
            )
        assertEquals(5, (out.end as ExportEnd.Done).leftOutParts)
        val got = back(out.xml, limits).mms.single()
        assertEquals(listOf(true, true, true, false, true, true), got.parts.map { it.leftOut })
    }

    @Test
    fun charactersXmlCannotHoldAreReplacedAndCounted() {
        val bad = "a\u0000\u0001\u000C\u001B\uD800b\uDC00\uFFFE"
        val out = export(Content(listOf(text(bad), text("fine"), text("\u000B"))))
        parses(out.xml)
        assertEquals("a\uFFFD\uFFFD\uFFFD\uFFFD\uFFFDb\uFFFD\uFFFD", back(out.xml).sms[0].body)
        assertEquals(2, (out.end as ExportEnd.Done).changedMessages)
    }

    @Test
    fun anExportThatCannotBeFinishedSaysSoAndIsNotClosed() {
        val some = export(Content(listOf(text("x")), whole = false))
        assertEquals(ExportProblem.UNREADABLE_CONTENT, (some.end as ExportEnd.Failed).problem)
        assertFalse(some.xml.contains("</smses>"))
        assertTrue(back(some.xml).end is ReadEnd.Damaged)
        val full =
            object : OutputStream() {
                override fun write(b: Int) = throw IOException("full")
            }
        val end = runBlocking { XmlExporter(Content(listOf(text("x"))), { 0 }, ZoneId.of("UTC")).write(full) }
        assertEquals(ExportProblem.WRITE_FAILED, (end as ExportEnd.Failed).problem)
    }
}
