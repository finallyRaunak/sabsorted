package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.store.FetchedContent
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsPart
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** More than a text part of the store holds, in two bytes a character. */
private val LONG_TEXT = "é".repeat(300_000)

/** What the network says of a part is made fit for Android's store. */
class FetchedContentTest {
    private val world = DownloadWorld()

    @After
    fun close() = world.close()

    private fun content(
        vararg parts: MmsPart,
        subject: String? = null,
    ): FetchedContent {
        val read = MmsRead.Retrieved("t", LAB_SENDER, emptyList(), emptyList(), subject, 1L, parts.toList(), true)
        return contentOf(read, null, 1, 1L, OwnNumbers())
    }

    private fun part(
        type: String,
        data: ByteArray = byteArrayOf(1),
        location: String? = null,
        name: String? = null,
    ) = MmsPart(type, data, 106, location, null, name)

    private fun locationOf(location: String) = content(part(JPEG, location = location)).parts.single().contentLocation

    @Test
    fun aLongNameIsCutToWholeCharactersWithItsExtension() {
        val hindi = "क".repeat(100) + ".jpg"
        val stored = content(part(JPEG, location = hindi, name = hindi)).parts.single()

        // 100 bytes: 32 characters of three bytes and the extension of four.
        assertEquals("क".repeat(32) + ".jpg", stored.contentLocation)
        assertEquals(stored.contentLocation, stored.name)
        assertEquals("a".repeat(100), locationOf("a".repeat(300)))
        assertEquals("a.jpg", locationOf("a.jpg"))
    }

    @Test
    fun aNameThatCannotBeAFileNameIsMadeOne() {
        assertEquals("c.jpg", locationOf("a/b\\c.jpg"))
        assertEquals("a.jpg", locationOf("a\u0000.j\u001Fpg"))
        assertNull(locationOf(".."))
        assertNull(locationOf("a/.."))
        assertNull(locationOf("."))
        assertNull(locationOf("/"))
        assertNull(locationOf(""))
    }

    @Test
    fun aTextTooLongForARowIsKeptAsAFileBesideItsBeginning() {
        val bytes = LONG_TEXT.toByteArray()

        val (beginning, whole) = content(part(PLAIN, bytes, location = "note")).parts

        assertEquals(PLAIN, beginning.contentType)
        assertEquals(LONG_TEXT.take(256 * 1024), beginning.text)
        assertEquals("application/octet-stream", whole.contentType)
        assertEquals("full-text-0.txt", whole.name)
        assertEquals("full-text-0.txt", whole.contentLocation)
        assertEquals("full-text-0.txt", beginning.name)
        assertNull(whole.text)
        assertArrayEquals(bytes, whole.data)
    }

    @Test
    fun aLayoutTooLongForARowIsKeptAsAFileAlone() {
        val stored = content(part("application/smil", LONG_TEXT.toByteArray())).parts.single()

        assertEquals("application/octet-stream", stored.contentType)
        assertEquals("full-layout-0.smil", stored.name)
        assertNull(stored.text)
    }

    @Test
    fun otherTextIsAFileAsTheStoreKeepsIt() {
        val stored = content(part("text/html", "<p>".toByteArray())).parts.single()

        assertNull(stored.text)
    }

    @Test
    fun aSubjectHasAThousandCharactersAtMost() {
        assertEquals("😀".repeat(1_000), content(part(JPEG), subject = "😀".repeat(1_200)).subject)
    }

    @Test
    fun aMessageWithNamesAndTextsThatAndroidWouldRefuseIsStillStored() {
        world.fetch(world.notice())

        world.answer(
            namedMessage(
                Triple(JPEG, "क".repeat(100) + ".jpg", byteArrayOf(1, 2)),
                Triple(JPEG, "a/b.jpg", byteArrayOf(3)),
                Triple(PLAIN, "note.txt", LONG_TEXT.toByteArray()),
                Triple("application/smil", "layout.smil", LONG_TEXT.toByteArray()),
                Triple("text/html", "page.html", "<p>Hi</p>".toByteArray()),
            ),
        )

        world.assertDone()
        val message = world.inbox().single()
        assertEquals(LONG_TEXT.take(256 * 1024), message.body)
        assertTrue(message.parts.any { it.byteLength == LONG_TEXT.toByteArray().size.toLong() })
        assertTrue(message.parts.any { it.contentType == "text/html" && it.byteLength == 9L })
    }
}
