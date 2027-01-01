package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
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
import com.itoolverse.sabsorted.data.model.StoredPart
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val PICTURE = ByteArray(200_000) { (it % 251).toByte() }

class PhoneContentTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val store = FakeMessageStore()
    private val content = FakeContent()
    private val unsent = FakeUnsent()
    private val handed = mutableListOf<ContentMessage>()
    private val bytes = mutableMapOf<Pair<Int, Int>, ByteArray>()

    private fun phone() = PhoneContent(store, content, unsent, { OwnNumbers() }, folder.root.resolve("spool"))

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
        store.add(storedSms(id = 7, body = "Second made-up text", subId = 1))
        store.add(storedSms(id = 3, body = "First made-up text", box = MessageBox.SENT))
        store.add(storedMms(id = 2))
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
        repeat(1_201) { store.add(storedSms(id = it + 1L)) }

        assertEquals(1_201, done().messages)
        assertEquals(1_201, handed.map { it.ref.id }.toSet().size)
    }

    @Test
    fun `drafts are left, and pictures not downloaded are counted`() {
        store.add(storedSms(id = 1, box = MessageBox.DRAFT))
        store.add(storedMms(id = 1, parts = emptyList(), notice = PictureNotice("t", "made-up", 10)))

        val end = done()

        assertEquals(0, end.messages)
        assertEquals(1, end.notDownloaded)
    }

    @Test
    fun `a message on its way is written as not sent, with what is known of it`() {
        unsent.state = FileSendState.FAILED
        store.add(storedSms(id = 1, box = MessageBox.OUTBOX))

        read()

        val sms = handed.single().record as BackupRecord.Sms
        assertEquals(FileBox.FAILED, sms.box)
        assertEquals(FileSendState.FAILED, sms.sendState)
    }

    @Test
    fun `a message that arrives meanwhile waits, and one removed moves nothing past us`() {
        repeat(600) { store.add(storedSms(id = it + 1L)) }

        val end =
            done(
                read {
                    if (it.ref.id == 1L) {
                        store.add(storedSms(id = 601))
                        store.remove(MessageRef(MessageKind.SMS, 2))
                        store.remove(MessageRef(MessageKind.SMS, 550))
                    }
                },
            )

        assertEquals(599, end.messages)
        assertTrue(handed.none { it.ref.id == 601L || it.ref.id == 550L })
        assertTrue(handed.any { it.ref.id == 600L })
    }

    @Test
    fun `a row that the count finds and no page gave ends the reading`() {
        store.add(storedSms(id = 5))
        var pages = 0
        store.onCall = { method ->
            // The second walk is the count: a row under the highest id is there by then.
            if (method == "stubs" && ++pages == 3) store.add(storedSms(id = 4))
        }

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `a store that gives no answer is not a phone without messages`() {
        store.add(storedSms())
        store.failNext = 1

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `a failed page in the middle ends the reading`() {
        store.add(storedSms())
        store.onCall = { if (it == "read") store.failNext = 1 }

        assertEquals(ContentEnd.StoreFailed, read())
    }

    @Test
    fun `no role`() {
        store.ready = false

        assertEquals(ContentEnd.NoAccess, read())
    }

    @Test
    fun `an empty phone is read as empty`() {
        assertEquals(0, done().messages)
    }

    @Test
    fun `a picture part comes whole, with its size, and nothing stays on disk`() {
        store.add(storedMms(parts = listOf(content.filePart(1, 0, PICTURE))))

        done()

        val part = mms.parts.single()
        assertEquals(PICTURE.size.toLong(), part.size)
        assertEquals("file-0", part.name)
        assertArrayEquals(PICTURE, bytes[1 to 0])
        assertTrue(!folder.root.resolve("spool").exists())
    }

    @Test
    fun `a part that breaks off in the middle is left out and counted, with the prints of the whole`() {
        val good = content.filePart(1, 0, byteArrayOf(1, 2, 3))
        val broken = content.filePart(1, 1, PICTURE)
        content.breaks[content.rowId(1, 1)] = 70_000
        val message = storedMms(parts = listOf(good, broken))
        store.add(message)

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
        store.add(storedMms(parts = listOf(StoredPart(0, "image/jpeg", null, 0, null))))

        assertEquals(1, done().leftOutParts)
        assertTrue(mms.parts.single().unreadable)
    }

    @Test
    fun `a part that changed since it was first read is written as it is read now`() {
        val part = content.filePart(1, 0, PICTURE)
        content.onOpen = {
            content.onOpen = {}
            content.put(1, 0, byteArrayOf(9, 9))
        }
        store.add(storedMms(parts = listOf(part)))

        done()

        assertEquals(2L, mms.parts.single().size)
        assertArrayEquals(byteArrayOf(9, 9), bytes[1 to 0])
    }

    @Test
    fun `a part over the limit is left out with its size and is not unreadable`() {
        content.plainPart(1, 0)
        val huge = StoredPart(0, "video/mp4", null, 33L * 1024 * 1024, "made-up")
        store.add(storedMms(parts = listOf(huge)))

        assertEquals(1, done().leftOutParts)

        val part = mms.parts.single()
        assertTrue(part.leftOut && !part.unreadable)
        assertEquals(33L * 1024 * 1024, part.size)
    }

    @Test
    fun `parts beyond the limits are listed, then only counted`() {
        repeat(1_105) { content.plainPart(1, it) }
        store.add(storedMms(parts = List(1_105) { textPart(it, "x") }))

        assertEquals(1_005, done().leftOutParts)

        assertEquals(1_100, mms.parts.size)
        assertEquals(1_000, mms.parts.count { it.leftOut })
        assertEquals(5, mms.moreLeftOut)
    }

    @Test
    fun `a long text goes in chunks`() {
        val long = "a".repeat(300_000)
        content.plainPart(1, 0)
        store.add(storedMms(parts = listOf(textPart(0, long))))

        done()

        assertNull(mms.parts.single().text)
        assertEquals(300_000L, mms.parts.single().size)
        assertEquals(long, bytes[1 to 0]?.decodeToString())
    }
}
