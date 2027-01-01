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

/** More than one call to the store carries. */
private val LONG_TEXT = "a".repeat(300_000)
private const val ROW_BYTES = 100 * 1024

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

    // Cutting to fit must not give the same name back: a sender can write one that ends in the number.
    @Test(timeout = 2_000)
    fun namesAtTheLimitThatEndInTheirNumberAreToldApart() {
        val full = "a".repeat(96) + ".jpg"
        val numbered = "a".repeat(94) + "-0.jpg"

        val stored = content(part(JPEG, location = full), part(JPEG, location = full), part(JPEG, location = numbered))

        assertEquals(
            3,
            stored.parts
                .map { it.contentLocation }
                .toSet()
                .size,
        )
        assertTrue(stored.parts.all { it.contentLocation!!.toByteArray().size <= 100 })
    }

    @Test
    fun aSendersNameIsNeverTakenForOneOfOurs() {
        val given = listOf("full-text-0.txt", "start-text-0.txt", "FULL-layout-1.smil", "a/full-text-9")

        val stored = given.map { content(part(JPEG, location = it, name = it)).parts.single() }

        val marked = listOf("x-full-text-0.txt", "x-start-text-0.txt", "x-FULL-layout-1.smil", "x-full-text-9")
        assertEquals(marked, stored.map { it.contentLocation })
        assertEquals(marked, stored.map { it.name })
    }

    @Test
    fun theWholeOfALongTextCanBeReadFromItsFile() {
        val text = "é".repeat(120_000)
        val latin = MmsPart(PLAIN, text.toByteArray(Charsets.ISO_8859_1), 4, null, null, null)

        val whole = content(latin).parts.last()

        assertArrayEquals(text.toByteArray(), whole.data)
    }

    @Test
    fun aNameThatCannotBeAFileNameIsMadeOne() {
        assertEquals("c.jpg", locationOf("a/b\\c.jpg"))
        assertEquals("a.jpg", locationOf("a\u0000.j\u001Fpg"))
        // None is left, and a file with none is numbered.
        listOf("..", "a/..", ".", "/", "").forEach { assertEquals("0-part", locationOf(it)) }
    }

    @Test
    fun aTextTooLongForARowIsKeptAsAFileBesideItsBeginning() {
        val bytes = LONG_TEXT.toByteArray()

        val (beginning, whole) = content(part(PLAIN, bytes, location = "note")).parts

        assertEquals(PLAIN, beginning.contentType)
        assertEquals(LONG_TEXT.take(ROW_BYTES), beginning.text)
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
    fun htmlStaysInTheTextColumnWithTheSameLimit() {
        assertEquals("<p>", content(part("text/html", "<p>".toByteArray())).parts.single().text)

        val (beginning, whole) = content(part("text/html", LONG_TEXT.toByteArray())).parts

        assertEquals("text/html", beginning.contentType)
        assertEquals(LONG_TEXT.take(ROW_BYTES), beginning.text)
        assertEquals("full-text-0.txt", beginning.name)
        assertEquals("full-text-0.txt", whole.name)
        assertEquals("application/octet-stream", whole.contentType)
        assertTrue(beginning.contentLocation != whole.contentLocation)
    }

    @Test
    fun aTextInARowEndsAtAWholeCharacter() {
        val (beginning, _) = content(part(PLAIN, "é".repeat(60_000).toByteArray())).parts

        assertEquals("é".repeat(ROW_BYTES / 2), beginning.text)
    }

    @Test
    fun aProtectedPartIsKeptAsBytes() {
        val stored = content(part("application/vnd.oma.drm.message", location = "a.dm")).parts.single()

        assertEquals("application/octet-stream", stored.contentType)
        assertEquals("a.dm", stored.contentLocation)
    }

    @Test
    fun theContentIdTheTypeAndTheAddressesHaveLimits() {
        val part = MmsPart("x/" + "y".repeat(300), byteArrayOf(1), 106, null, "i".repeat(300), null)
        val long = "+" + "5".repeat(500)
        val read = MmsRead.Retrieved("t", long, listOf(long), listOf(long), null, 1L, listOf(part), true)

        val content = contentOf(read, null, 1, 1L, OwnNumbers())

        assertEquals("application/octet-stream", content.parts.single().contentType)
        assertEquals("i".repeat(200), content.parts.single().contentId)
        val cut = long.take(320)
        assertEquals(listOf(cut, cut, cut), listOf(content.sender, content.to.single(), content.cc.single()))
        assertEquals(setOf(cut), content.chat)
    }

    @Test
    fun partsThatWouldShareAFileAreToldApart() {
        val long = "n".repeat(150)
        val stored =
            content(
                part(JPEG, location = "a.jpg", name = "a.jpg"),
                part(JPEG, location = "b/a.jpg"),
                part(JPEG, location = long + "1.jpg"),
                part(JPEG, location = long + "2.jpg"),
                part(JPEG),
                part(JPEG),
                part(PLAIN, location = "note"),
                part(PLAIN, location = "note"),
            ).parts

        val files = stored.take(6).map { it.contentLocation!! }
        assertEquals(6, files.toSet().size)
        assertEquals(listOf("0-a.jpg", "1-a.jpg"), files.take(2))
        assertEquals("4-part", files[4])
        assertEquals("0-a.jpg", stored[0].name)
        assertTrue(files.all { it.toByteArray().size <= 100 })
        // A text in its row has no file to share.
        assertEquals(listOf("note", "note"), stored.drop(6).map { it.contentLocation })
    }

    @Test
    fun onePartWithoutANameLeavesTheNamesOfTheOthers() {
        val stored =
            content(
                part(JPEG, location = "a.jpg", name = "a.jpg"),
                part(JPEG),
                part(JPEG, location = "b.jpg"),
                part(JPEG, location = "c.jpg"),
                part(JPEG, location = "c.jpg"),
            ).parts

        assertEquals(listOf("a.jpg", "1-part", "b.jpg", "3-c.jpg", "4-c.jpg"), stored.map { it.contentLocation })
        assertEquals("a.jpg", stored[0].name)
    }

    @Test
    fun namesThatAreStillEqualThenAreAllNumbered() {
        val stored =
            content(
                part(JPEG, location = "a.jpg"),
                part(JPEG, location = "a.jpg"),
                part(JPEG, location = "0-a.jpg"),
            ).parts

        assertEquals(listOf("0-a.jpg", "1-a.jpg", "2-0-a.jpg"), stored.map { it.contentLocation })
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
                Triple("text/html", "long.html", LONG_TEXT.toByteArray()),
                Triple("application/vnd.oma.drm.message", "a.dm", byteArrayOf(4)),
                Triple(JPEG, "same.jpg", byteArrayOf(5)),
                Triple(JPEG, "same.jpg", byteArrayOf(6)),
            ),
        )

        world.assertDone()
        val message = world.inbox().single()
        assertEquals(LONG_TEXT.take(ROW_BYTES), message.body)
        assertTrue(message.parts.any { it.byteLength == LONG_TEXT.toByteArray().size.toLong() })
        assertTrue(message.parts.any { it.contentType == "text/html" && it.byteLength == 9L })
    }
}
