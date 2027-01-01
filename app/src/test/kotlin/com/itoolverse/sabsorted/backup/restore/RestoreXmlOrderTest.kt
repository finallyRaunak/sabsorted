package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.FakeContent
import com.itoolverse.sabsorted.backup.FakeUnsent
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.PhoneExportContent
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.xml.XmlExporter
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.backup.xml.addr
import com.itoolverse.sabsorted.backup.xml.base64
import com.itoolverse.sabsorted.backup.xml.mms
import com.itoolverse.sabsorted.backup.xml.smses
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.user.RestoreSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import kotlin.random.Random

private const val SMIL = "<smil/>"

// A file need not give the parts of a picture message in the order the phone has them. Whatever the two orders,
// a message is not added where it is, and not twice.
class RestoreXmlOrderTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val content = FakeContent()

    private fun RestoreWorld.from(xml: String) {
        files.real = { XmlSource({ xml.byteInputStream() }, scratchFolder) }
    }

    private suspend fun RestoreWorld.exported(): String {
        val export =
            PhoneExportContent(sync.store, content, FakeUnsent(), { OwnNumbers() }, File(scratchFolder, "export"))
        val out = ByteArrayOutputStream()
        XmlExporter(export, { 0 }, ZoneOffset.UTC).write(out)
        return out.toString("UTF-8")
    }

    /** Puts a picture message on the phone with parts of [kinds], in this order. */
    private fun RestoreWorld.onPhone(
        id: Long,
        kinds: List<Int>,
        date: Long = TIME,
    ) {
        val parts =
            kinds.mapIndexed { place, kind ->
                val row = content.rowId(id, place)

                fun text(
                    type: String,
                    text: String,
                ): StoredPart {
                    content.plainPart(id, place)
                    return StoredPart(place, type, text, text.length.toLong(), null, row)
                }

                fun file(type: String): StoredPart {
                    val made = content.filePart(id, place, byteArrayOf(kind.toByte(), 2, 3), type)
                    return StoredPart(place, type, null, made.byteLength, made.sha256, row)
                }
                when (kind) {
                    0 -> text("application/smil", SMIL)
                    1 -> text("text/plain", "Made-up words")
                    2 -> text("text/plain", "")
                    3 -> file("image/jpeg")
                    4 -> file("image/png")
                    else -> file("video/mp4")
                }
            }
        sync.store.add(storedMms(id = id, dateMs = date, parts = parts))
    }

    /** Nothing is added where the messages are; and on an empty phone they are added once only. */
    private suspend fun RestoreWorld.addsNothingTwice(
        xml: String,
        what: String,
        isOnPhone: Boolean,
    ) {
        from(xml)
        if (isOnPhone) assertEquals(what, 0, counts(RestoreSource.XML).toAdd)
        val had = messages().size
        sync.store.clear()
        restore(RestoreSource.XML)
        val added = messages().size
        if (isOnPhone) assertEquals(what, had, added)
        assertEquals(what, 0, counts(RestoreSource.XML).toAdd)
    }

    @Test
    fun `this app's own export of parts in any order is not added again`() =
        world.run {
            val random = Random(1)
            repeat(40) { run ->
                sync.store.clear()
                // A layout more often than not, and not first in most of those.
                val kinds = (listOf(0) + (1..5)).shuffled(random).take(1 + random.nextInt(5))
                val date = TIME + run * 10_000
                onPhone(run * 2 + 1L, kinds, date)
                if (run % 4 == 0) onPhone(run * 2 + 2L, kinds, date)

                addsNothingTwice(exported(), "parts $kinds", isOnPhone = true)
            }
        }

    @Test
    fun `twins whose parts stand in different orders are each found again`() =
        world.run {
            onPhone(1, listOf(1, 0))
            onPhone(2, listOf(0, 1))

            addsNothingTwice(exported(), "twins", isOnPhone = true)
        }

    private fun part(
        number: String?,
        kind: Int,
    ): String {
        val seq = number?.let { "seq=\"$it\"" }.orEmpty()
        return when (kind) {
            0 -> "<part $seq ct=\"application/smil\" text=\"&lt;smil/&gt;\" />"
            1 -> "<part $seq ct=\"text/plain\" text=\"Made-up words\" />"
            else -> "<part $seq ct=\"image/jpeg\" data=\"${base64(byteArrayOf(kind.toByte(), 2, 3))}\" />"
        }
    }

    private fun xmlOf(vararg parts: String) =
        smses(
            mms(
                parts.joinToString(""),
                addr("+915550000001", 137),
                "date=\"$TIME\" msg_box=\"1\" read=\"1\" m_type=\"132\"",
            ),
        )

    @Test
    fun `a file with any numbers on its parts is added once`() =
        world.run {
            val numbers = listOf("-1", "0", "1", "1", "2", null, "x", "3000000000", "99999999999999999999")
            val random = Random(2)
            repeat(40) {
                val parts = List(1 + random.nextInt(5)) { part(numbers.random(random), random.nextInt(4)) }
                sync.store.clear()

                addsNothingTwice(xmlOf(*parts.toTypedArray()), parts.toString(), isOnPhone = false)
            }
        }

    /** The backup file of what is on the phone now. */
    private suspend fun RestoreWorld.backedUp(): ByteArray {
        val out = ByteArrayOutputStream()
        val phone =
            PhoneContent(sync.store, content, FakeUnsent(), { OwnNumbers() }, File(scratchFolder, "spool"))
        BackupWriter(out, Protection.None, 1, "made-up").use { writer ->
            writer.write(manifest())
            phone.messages { message ->
                writer.write(message.record)
                message.parts.forEach { part ->
                    part.open().use { writer.part(message.record.n, part.index, part.size, it) }
                }
            }
            writer.finish()
        }
        return out.toByteArray()
    }

    private suspend fun RestoreWorld.take(
        source: RestoreSource,
        backup: ByteArray,
        xml: String,
    ) {
        if (source == RestoreSource.XML) {
            from(xml)
        } else {
            files.real = { BackupReader().source({ backup.inputStream() }, Unlock.None) }
        }
        restore(source)
    }

    // A layout first, last and in the middle; taken one file after the other, both ways round.
    private fun oneFileThenTheOther(isEmptyFirst: Boolean) =
        world.run {
            val both = listOf(RestoreSource.BACKUP, RestoreSource.XML)
            val layouts = listOf(listOf(0, 1), listOf(1, 0), listOf(1, 0, 3), listOf(3, 0, 1, 4))
            val cases = layouts.flatMap { listOf(it to both, it to both.reversed()) }
            cases.forEachIndexed { at, (kinds, order) ->
                sync.store.clear()
                onPhone(at + 1L, kinds)
                val backup = backedUp()
                val xml = exported()
                if (isEmptyFirst) sync.store.clear()

                (order + order.first()).forEach { source ->
                    take(source, backup, xml)
                    assertEquals("parts $kinds, $order, at $source", 1, messages().size)
                }
            }
        }

    @Test
    fun `a backup and an export add a message once to an empty phone`() = oneFileThenTheOther(isEmptyFirst = true)

    @Test
    fun `a backup and an export add nothing to the phone they came from`() = oneFileThenTheOther(isEmptyFirst = false)

    // Other apps may number every part 0 and put the layout last, or give it no number.
    @Test
    fun `a file with its layout last is added once, and found where it stands so`() =
        world.run {
            listOf("0", null).forEach { number ->
                sync.store.clear()
                val xml = xmlOf(part(number, 1), part(number, 0))
                addsNothingTwice(xml, "numbered $number", isOnPhone = false)
                assertEquals(listOf("text/plain", "application/smil"), messages().single().parts.map { it.contentType })

                sync.store.clear()
                onPhone(1, listOf(1, 0))
                from(xml)
                assertEquals(0, counts(RestoreSource.XML).toAdd)
            }
        }

    @Test
    fun `parts numbered beyond an Int keep their place`() =
        world.run {
            sync.store.add(storedMms(dateMs = TIME, parts = listOf(textPart(0, "First"), textPart(1, "Second"))))

            fun words(
                number: String,
                text: String,
            ) = "<part seq=\"$number\" ct=\"text/plain\" text=\"$text\" />"
            from(xmlOf(words("3000000000", "Second"), words("1", "First")))

            assertEquals(0, counts(RestoreSource.XML).toAdd)
        }
}
