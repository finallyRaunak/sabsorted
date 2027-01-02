package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.PictureNotice
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val PICTURE = ByteArray(200_000) { (it % 251).toByte() }

class PhoneContentTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val real = FakeMessageStore()
    private val store = BrokenStore(real)
    private val content = FakeContent()
    private val unsent = FakeUnsent()
    private val handed = mutableListOf<ContentMessage>()
    private val bytes = mutableMapOf<Pair<Int, Int>, ByteArray>()

    /** What happens during the short wait before a second look. */
    private var meanwhile: () -> Unit = {}
    private var moments = 0

    private fun phone() =
        PhoneContent(store, content, unsent, { OwnNumbers() }, folder.root.resolve("spool")) {
            moments++
            meanwhile()
        }

    private fun read(during: (ContentMessage) -> Unit = {}): ContentEnd =
        runBlocking {
            phone().messages { message ->
                handed += message
                message.parts.forEach { part ->
                    bytes[message.record.n to part.index] = part.open().use { it.readBytes() }
                }
                during(message)
            }
        }

    private fun done(end: ContentEnd = read()) = end as ContentEnd.Done

    private val mms get() = handed.map { it.record }.filterIsInstance<BackupRecord.Mms>().single()

    @Test
    fun `sms then picture messages, by id, numbered from 1`() {
        real.add(storedSms(id = 7, body = "Second made-up text", subId = 1))
        real.add(storedSms(id = 3, body = "First made-up text", box = MessageBox.SENT))
        real.add(storedMms(id = 2))
        content.plainPart(2, 0)

        assertEquals(3, done().messages)

        assertEquals(listOf(1, 2, 3), handed.map { it.record.n })
        assertEquals(listOf(3L, 7L, 2L), handed.map { it.ref.id })
        val second = handed[1].record as BackupRecord.Sms
        assertEquals(0, second.simSlot)
        assertEquals("Made-up SIM", second.simLabel)
        assertEquals(FileBox.SENT, (handed[0].record as BackupRecord.Sms).box)
        assertNull(mms.contentPrint)
        assertNull(mms.exactPrint)
    }

    @Test
    fun `more than a page is read whole, and nothing twice`() {
        repeat(1_201) { real.add(storedSms(id = it + 1L)) }

        assertEquals(1_201, done().messages)
        assertEquals(1_201, handed.map { it.ref.id }.toSet().size)
    }

    @Test
    fun `drafts are left, and pictures not downloaded are counted`() {
        real.add(storedSms(id = 1, box = MessageBox.DRAFT))
        real.add(storedMms(id = 1, parts = emptyList(), notice = PictureNotice("t", "made-up", 10)))

        val end = done()

        assertEquals(0, end.messages)
        assertEquals(1, end.notDownloaded)
    }

    @Test
    fun `a message on its way is written as not sent, with what is known of it`() {
        unsent.state = FileSendState.FAILED
        real.add(storedSms(id = 1, box = MessageBox.OUTBOX))

        read()

        val sms = handed.single().record as BackupRecord.Sms
        assertEquals(FileBox.FAILED, sms.box)
        assertEquals(FileSendState.FAILED, sms.sendState)
    }

    @Test
    fun `a message that arrives meanwhile waits, and one removed moves nothing past us`() {
        repeat(600) { real.add(storedSms(id = it + 1L)) }

        val end =
            done(
                read {
                    if (it.ref.id == 1L) {
                        real.add(storedSms(id = 601))
                        real.remove(MessageRef(MessageKind.SMS, 2))
                        real.remove(MessageRef(MessageKind.SMS, 550))
                    }
                },
            )

        assertEquals(599, end.messages)
        assertTrue(handed.none { it.ref.id == 601L || it.ref.id == 550L })
        assertTrue(handed.any { it.ref.id == 600L })
    }

    @Test
    fun `a message the store holds and never gives ends the reading`() {
        real.add(storedSms(id = 5))
        real.add(storedSms(id = 6))
        store.omitted += MessageRef(MessageKind.SMS, 5)

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `an id given to another message before the count is read once more`() {
        real.add(storedSms(id = 1))
        real.add(storedSms(id = 2))
        var walks = 0
        var reads = 0
        real.onCall = { method ->
            if (method == "read" && ++reads == 1) real.remove(MessageRef(MessageKind.SMS, 2))
            // The fourth is the first of the count.
            if (method == "stubs" && ++walks == 4) real.add(storedSms(id = 2, body = "Another made-up one"))
        }

        assertEquals(2, done().messages)
        assertEquals("Another made-up one", (handed.last().record as BackupRecord.Sms).body)
    }

    @Test
    fun `an id given to another message during the count does not end the reading`() {
        real.add(storedSms(id = 1))
        real.add(storedSms(id = 2))
        var walks = 0
        var reads = 0
        real.onCall = { method ->
            if (method == "read" && ++reads == 1) real.remove(MessageRef(MessageKind.SMS, 2))
            // The seventh is the count itself.
            if (method == "stubs" && ++walks == 7) real.add(storedSms(id = 2, body = "Another made-up one"))
        }

        assertEquals(2, done().messages)
        assertEquals("Another made-up one", (handed.last().record as BackupRecord.Sms).body)
    }

    // A picture message with a part that cannot be read: [change] comes while the other one is copied.
    private fun changedWhileCopied(change: (StoredMessage) -> Unit): ContentEnd.Done {
        val good = content.filePart(1, 0, byteArrayOf(1, 2, 3))
        val broken = content.filePart(1, 1, PICTURE)
        content.breaks[content.rowId(1, 1)] = 70_000
        val message = storedMms(parts = listOf(good, broken))
        real.add(message)
        var isChanged = false
        content.onOpen = {
            if (!isChanged) {
                isChanged = true
                change(message)
            }
        }
        return done()
    }

    private fun assertWrittenAndCounted(end: ContentEnd.Done) {
        assertEquals(1, end.messages)
        assertEquals(1, end.leftOutParts)
        assertEquals(1, handed.size)
    }

    @Test
    fun `a message one of whose part rows gets a new id is written and its broken part counted`() {
        assertWrittenAndCounted(changedWhileCopied { content.renumber(1, 1) })
    }

    @Test
    fun `a message whose date changes while it is copied is read again`() {
        assertWrittenAndCounted(
            changedWhileCopied {
                real.replace(it.ref, storedMms(parts = it.parts, dateMs = it.dateMs + 1_000))
            },
        )
        assertEquals(MADE_UP_TIME + 1_000, mms.date)
    }

    @Test
    fun `a message the store does not answer for once is read again`() {
        assertWrittenAndCounted(changedWhileCopied { store.blankStubsAt = 1 })
    }

    @Test
    fun `a message whose only part row gets a new id is there after a moment, and is written`() {
        val part = content.filePart(1, 0, PICTURE)
        real.add(storedMms(parts = listOf(part)))
        content.breaks[content.rowId(1, 0)] = 70_000
        var isChanged = false
        content.onOpen = {
            if (!isChanged) {
                isChanged = true
                content.renumber(1, 0)
            }
        }

        assertWrittenAndCounted(done())
        assertEquals(1, moments)
    }

    @Test
    fun `a message read without the parts it had is looked at again, and left out when it is gone`() {
        content.plainPart(1, 0)
        real.add(storedMms())
        content.onParts = { content.removeParts(it) }
        meanwhile = { real.remove(MessageRef(MessageKind.MMS, 1)) }

        val end = done()

        assertEquals(0, end.messages)
        assertEquals(1, moments)
    }

    @Test
    fun `a message read with no parts at all is looked at again, and left out when it is gone`() {
        real.add(storedMms(parts = emptyList()))
        meanwhile = { real.remove(MessageRef(MessageKind.MMS, 1)) }

        assertEquals(0, done().messages)
        assertEquals(1, moments)
    }

    @Test
    fun `a message with no parts that stays is written after one look`() {
        real.add(storedMms(parts = emptyList()))

        assertEquals(1, done().messages)
        assertEquals(1, moments)
    }

    @Test
    fun `many messages with no parts are all written, and only the first are waited for`() {
        (1L..100L).forEach { real.add(storedMms(id = it, parts = emptyList())) }

        assertEquals(100, done().messages)
        assertEquals(40, moments)
    }

    @Test
    fun `a message whose parts are gone for good while it stays ends the reading`() {
        content.plainPart(1, 0)
        real.add(storedMms())
        content.onParts = { content.removeParts(it) }

        assertEquals(ContentEnd.StoreFailed, read())
        assertEquals(1, moments)
    }

    @Test
    fun `a message whose date changes every time it is copied ends the reading`() {
        val part = content.filePart(1, 0, PICTURE)
        real.add(storedMms(parts = listOf(part)))
        content.breaks[content.rowId(1, 0)] = 70_000
        var changes = 0
        content.onOpen = {
            real.replace(MessageRef(MessageKind.MMS, 1), storedMms(parts = listOf(part), dateMs = ++changes * 1_000L))
        }

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `a message the store lists, never gives and does not answer for ends the reading`() {
        real.add(storedSms(id = 5))
        store.omitted += MessageRef(MessageKind.SMS, 5)
        store.blankStubsAt = Int.MAX_VALUE

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `a draft that is sent to the inbox meanwhile is taken`() {
        real.add(storedSms(id = 1, box = MessageBox.DRAFT))
        var walks = 0
        real.onCall = { method ->
            if (method == "stubs" && ++walks == 4) real.replace(MessageRef(MessageKind.SMS, 1), storedSms(id = 1))
        }

        assertEquals(1, done().messages)
    }

    @Test
    fun `a picture message deleted between its read and its parts is just gone`() {
        content.plainPart(1, 0)
        real.add(storedMms())
        content.onParts = {
            real.remove(MessageRef(MessageKind.MMS, it))
            content.removeParts(it)
        }

        val end = done()

        assertEquals(0, end.messages)
        assertEquals(0, end.unreadable)
    }

    @Test
    fun `a notice downloaded before its page is counted`() {
        content.noticeIds = listOf(1, 2)
        content.plainPart(3, 0)
        real.add(storedMms(id = 2, parts = emptyList(), notice = PictureNotice("t", "made-up", 10)))
        real.add(storedMms(id = 3))

        assertEquals(2, done().notDownloaded)
    }

    private fun pictures(count: Int) =
        repeat(count) {
            content.plainPart(it + 1L, 0)
            real.add(storedMms(id = it + 1L))
        }

    @Test
    fun `a picture message the store never gives is asked for twice, left out and counted`() {
        pictures(3)
        val ref = MessageRef(MessageKind.MMS, 2)
        store.broken += ref

        val end = done()

        assertEquals(2, end.messages)
        assertEquals(1, end.unreadable)
        assertEquals(listOf(1L, 3L), handed.map { it.ref.id })
        assertEquals(listOf(1, 2), handed.map { it.record.n })
        assertEquals(2, store.asked[ref])
    }

    @Test
    fun `so is one whose parts the store never gives`() {
        pictures(3)
        content.partsFail += 2

        val end = done()

        assertEquals(2, end.messages)
        assertEquals(1, end.unreadable)
    }

    @Test
    fun `ten such are left out, eleven end the reading`() {
        pictures(12)
        (1L..10L).forEach { content.partsFail += it }
        assertEquals(10, done().unreadable)

        content.partsFail += 11
        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `a store that falls silent over a picture message still ends the reading`() {
        pictures(1)
        real.onCall = { if (it == "read") real.failNext = 1_000 }

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `a store that gives no answer is not a phone without messages`() {
        real.add(storedSms())
        real.failNext = 1

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `a failed page in the middle ends the reading`() {
        real.add(storedSms())
        real.onCall = { if (it == "read") real.failNext = 1 }

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `no role`() {
        real.ready = false

        assertEquals(ContentEnd.NoAccess, read())
    }

    @Test
    fun `an empty phone is read as empty`() {
        assertEquals(0, done().messages)
    }

    @Test
    fun `a picture part comes whole, with its size, and nothing stays on disk`() {
        real.add(storedMms(parts = listOf(content.filePart(1, 0, PICTURE))))

        done()

        val part = mms.parts.single()
        assertEquals(PICTURE.size.toLong(), part.size)
        assertEquals("file-0", part.name)
        assertArrayEquals(PICTURE, bytes[1 to 0])
        assertTrue(
            folder.root
                .resolve("spool")
                .list()
                .orEmpty()
                .isEmpty(),
        )
    }

    @Test
    fun `a part that breaks off in the middle is left out and counted, with the prints of the whole`() {
        val good = content.filePart(1, 0, byteArrayOf(1, 2, 3))
        val broken = content.filePart(1, 1, PICTURE)
        content.breaks[content.rowId(1, 1)] = 70_000
        val message = storedMms(parts = listOf(good, broken))
        real.add(message)

        val end = done()

        assertEquals(1, end.leftOutParts)
        val part = mms.parts[1]
        assertTrue(part.leftOut && part.unreadable)
        assertEquals(1, handed.single().parts.size)
        assertEquals(printsOf(message, OwnNumbers()).exact, mms.exactPrint)
        assertEquals(printsOf(message, OwnNumbers()).fingerprint, mms.fingerprint)
        val kept = storedMms(parts = listOf(good))
        assertEquals(exactPrintOf(kept, OwnNumbers()), mms.contentPrint)
    }

    @Test
    fun `a part the store could not read at all is left out`() {
        content.plainPart(1, 0)
        real.add(storedMms(parts = listOf(StoredPart(0, "image/jpeg", null, 0, null))))

        assertEquals(1, done().leftOutParts)
        assertTrue(mms.parts.single().unreadable)
    }

    @Test
    fun `a part that differs once from what was first read is read once more`() {
        val part = content.filePart(1, 0, PICTURE)
        var opens = 0
        content.onOpen = { content.put(1, 0, if (++opens == 1) byteArrayOf(9, 9) else PICTURE) }
        real.add(storedMms(parts = listOf(part)))

        assertEquals(0, done().leftOutParts)

        assertArrayEquals(PICTURE, bytes[1 to 0])
    }

    @Test
    fun `a part that still differs is left out as unreadable and counted`() {
        val part = content.filePart(1, 0, PICTURE)
        content.put(1, 0, ByteArray(PICTURE.size))
        val message = storedMms(parts = listOf(part))
        real.add(message)

        assertEquals(1, done().leftOutParts)

        assertTrue(mms.parts.single().unreadable)
        assertTrue(handed.single().parts.isEmpty())
        assertEquals(printsOf(message, OwnNumbers()).exact, mms.exactPrint)
    }

    @Test
    fun `parts are told apart by their row, not by their place`() {
        val first = content.filePart(1, 0, byteArrayOf(1))
        val second = content.filePart(1, 1, byteArrayOf(2, 2))

        fun at(
            index: Int,
            part: StoredPart,
        ) = StoredPart(index, part.contentType, null, part.byteLength, part.sha256, part.rowId)
        real.add(storedMms(parts = listOf(at(0, second), at(1, first))))

        assertEquals(0, done().leftOutParts)

        assertEquals(listOf("file-1", "file-0"), mms.parts.map { it.name })
        assertArrayEquals(byteArrayOf(2, 2), bytes[1 to 0])
    }

    @Test
    fun `half of a character pair in a long text is never written as a question mark`() {
        val long = "a".repeat(300_000) + Char(0xD800) + "b"
        content.plainPart(1, 0)
        real.add(storedMms(parts = listOf(textPart(0, long))))

        done()

        val written = bytes.getValue(1 to 0).decodeToString()
        assertEquals("a".repeat(300_000) + Char(0xFFFD) + "b", written)
        val size = written.toByteArray().size.toLong()
        val kept = storedMms(parts = listOf(StoredPart(0, "text/plain", written, size, null)))
        assertEquals(exactPrintOf(kept, OwnNumbers()), mms.contentPrint)
        assertEquals(printsOf(storedMms(parts = listOf(textPart(0, long))), OwnNumbers()).exact, mms.exactPrint)
    }

    @Test
    fun `a part over the limit is left out with its size and is not unreadable`() {
        content.plainPart(1, 0)
        val huge = StoredPart(0, "video/mp4", null, 33L * 1024 * 1024, "made-up")
        real.add(storedMms(parts = listOf(huge)))

        assertEquals(1, done().leftOutParts)

        val part = mms.parts.single()
        assertTrue(part.leftOut && !part.unreadable)
        assertEquals(33L * 1024 * 1024, part.size)
    }

    @Test
    fun `parts beyond the limits are listed, then only counted`() {
        repeat(1_105) { content.plainPart(1, it) }
        real.add(storedMms(parts = List(1_105) { textPart(it, "x") }))

        assertEquals(1_005, done().leftOutParts)

        assertEquals(1_100, mms.parts.size)
        assertEquals(1_000, mms.parts.count { it.leftOut })
        assertEquals(5, mms.moreLeftOut)
    }

    @Test
    fun `a long text goes in chunks`() {
        val long = "a".repeat(300_000)
        content.plainPart(1, 0)
        real.add(storedMms(parts = listOf(textPart(0, long))))

        done()

        assertNull(mms.parts.single().text)
        assertEquals(300_000L, mms.parts.single().size)
        assertEquals(long, bytes[1 to 0]?.decodeToString())
    }

    @Test
    fun `a picture message deleted while it could not be read is not counted`() {
        pictures(1)
        store.broken += MessageRef(MessageKind.MMS, 1)
        real.onCall = { if (it == "stubsAt") real.remove(MessageRef(MessageKind.MMS, 1)) }

        assertEquals(0, done().unreadable)
    }

    @Test
    fun `nothing set aside stays when the reading is broken off`() {
        real.add(storedMms(parts = listOf(content.filePart(1, 0, PICTURE))))

        assertThrows(IllegalStateException::class.java) { read { error("made-up") } }

        assertTrue(
            folder.root
                .resolve("spool")
                .list()
                .orEmpty()
                .isEmpty(),
        )
    }

    @Test
    fun `two readings of one folder keep their own parts`() {
        real.add(storedMms(id = 1, parts = listOf(content.filePart(1, 0, PICTURE))))
        var seen: ByteArray? = null

        read { first ->
            runBlocking { phone().messages {} }
            phone().clear()
            seen =
                first.parts
                    .single()
                    .open()
                    .use { it.readBytes() }
        }

        assertArrayEquals(PICTURE, seen)
    }

    @Test
    fun `what a dead run left is removed by the next reading, and nothing stays after one`() {
        val left = folder.root.resolve("spool/run-dead/part-0")
        left.parentFile?.mkdirs()
        left.writeText("made-up")
        real.add(storedMms(id = 1, parts = listOf(content.filePart(1, 0, PICTURE))))

        read()

        assertTrue(
            folder.root
                .resolve("spool")
                .list()
                .orEmpty()
                .isEmpty(),
        )
    }
}
