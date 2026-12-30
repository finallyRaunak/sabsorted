package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.messaging.fake.FakeFetchedTables
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.fake.fakeFetchedStore
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsPart
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val MESSAGES = 5_000
private const val MOST_PARTS = 12
private const val LONG_ONE_IN = 200
private const val LONG = 100 * 1024 + 1

private val NAMES =
    listOf(
        null,
        "",
        "a.jpg",
        "b/a.jpg",
        "..",
        ".jpg",
        "a".repeat(96) + ".jpg",
        "a".repeat(94) + "-0.jpg",
        "a".repeat(94) + "-1.jpg",
        "a".repeat(100),
        "a".repeat(98) + "-0",
        "क".repeat(60) + ".jpg",
        "." + "e".repeat(200),
        "0-a.jpg",
        "1-part",
        "part",
        "full-text-0.txt",
        "full-text-1.txt",
        "start-text-0.txt",
        "full-layout-0.smil",
        "x-full-text-0.txt",
    )

private val TYPES = listOf("text/plain", "text/html", "application/smil", JPEG, "application/vnd.oma.drm.message")
private val TEXT_TYPES = TYPES.take(3)

/** Messages of parts with the worst names: each ends, and the store takes every part. */
class FetchedPartsRandomTest {
    private val tables = FakeFetchedTables(FakeReceiveTables())
    private val store = fakeFetchedStore(tables, MadePhone())
    private val long = ByteArray(LONG) { 'a'.code.toByte() }

    @Test(timeout = 20_000)
    fun everyPartIsStoredUnderANameOfItsOwn() {
        repeat(MESSAGES) { seed -> check(Random(seed), "seed $seed") }
    }

    private fun check(
        random: Random,
        where: String,
    ) {
        val parts = List(random.nextInt(MOST_PARTS + 1)) { part(random) }
        val read = MmsRead.Retrieved("t", LAB_SENDER, emptyList(), emptyList(), null, 1L, parts, true)

        val content = contentOf(read, null, 1, 1L, OwnNumbers())

        // A long text or HTML becomes its beginning and the file; a long layout the file alone.
        val extra = parts.count { it.data.size == LONG && it.contentType != "application/smil" }
        assertEquals("$where parts", parts.size + extra, content.parts.size)
        val files = content.parts.filter(::hasOwnFile).map { it.contentLocation }
        assertEquals("$where files $files", files.size, files.toSet().size)
        val names = content.parts.flatMap { listOfNotNull(it.name, it.contentLocation) }
        assertTrue("$where long name", names.all { it.toByteArray().size <= 100 })
        val id = store.insertDraft(content, "w")
        assertTrue("$where draft", id > 0 && store.fill(id, content) && store.isWhole(id, content))
        store.deleteDraft(id, "w")
    }

    private fun hasOwnFile(part: FetchedPart) =
        part.contentType != "text/plain" && part.contentType != "application/smil"

    private fun part(random: Random): MmsPart {
        val type = TYPES.random(random)
        val isLong = type in TEXT_TYPES && random.nextInt(LONG_ONE_IN) == 0
        val data = if (isLong) long else byteArrayOf('h'.code.toByte())
        return MmsPart(type, data, 106, NAMES.random(random), null, NAMES.random(random))
    }
}
