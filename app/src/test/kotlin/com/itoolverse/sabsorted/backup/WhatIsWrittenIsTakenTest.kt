package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

private const val MIB = 1024 * 1024

// At each limit of a message and one beyond it: what the writer writes, the reader reads back and the restore takes.
internal class WhatIsWrittenIsTakenTest : WrittenFileWorld() {
    private fun textRow(
        place: Int,
        chars: Int,
    ): StoredPart {
        content.plainPart(1, place)
        return StoredPart(place, "text/plain", longText(chars), chars.toLong(), null, content.rowId(1, place))
    }

    /** Texts of exactly 32 MiB, each short enough to add and too long to stand within the record. */
    private fun allTheTexts(): List<StoredPart> {
        val last = (32 * MIB - 66 * MOST_BODY_CHARS) / 2
        return List(66) { textRow(it, MOST_BODY_CHARS) } + textRow(66, last) + textRow(67, last)
    }

    @Test
    fun `a body at the limit is put back`() {
        store.add(storedSms(body = longText(MOST_BODY_CHARS)))

        val made = write()

        assertEquals(0, made.end?.tooLong)
        assertEquals(1, preview(made).counts.toAdd)
    }

    @Test
    fun `a body over the limit stays in the file and is counted by the run and by the restore`() {
        store.add(storedSms(id = 1, body = longText(MOST_BODY_CHARS + 1)))
        store.add(storedSms(id = 2))

        val made = write()

        assertEquals(1, made.end?.tooLong)
        assertEquals(2, made.written.messages)
        val counts = preview(made).counts
        assertEquals(1, counts.toAdd)
        assertEquals(1, counts.skippedInFile[SkipReason.OVER_LIMIT])
    }

    @Test
    fun `texts that fill what a restore holds of one message are all written`() {
        store.add(storedMms(parts = allTheTexts()))

        val made = write()

        assertEquals(0, made.end?.leftOutParts)
        assertEquals(1, preview(made).counts.toAdd)
    }

    @Test
    fun `a text beyond what a restore holds of one message is left out and counted`() {
        // The last is over the room for texts within the record, so it goes in chunks too.
        val parts = allTheTexts() + textRow(68, 300 * 1024) + textRow(69, 5)
        store.add(storedMms(parts = parts))

        val made = write()

        assertEquals(1, made.end?.leftOutParts)
        val counts = preview(made).counts
        assertEquals(1, counts.toAdd)
        assertEquals(1, counts.leftOutParts)
    }

    private fun fileText(
        place: Int,
        chars: Int,
    ) = content.filePart(1, place, ByteArray(chars) { 'a'.code.toByte() }, "text/plain")

    @Test
    fun `a text kept in a file takes room like any other`() {
        store.add(storedMms(parts = listOf(fileText(0, 16 * MIB), textRow(1, 16 * MIB), textRow(2, 300 * 1024))))

        assertEquals(1, write().end?.leftOutParts)
    }

    @Test
    fun `pictures take none of the room for texts`() {
        val picture = content.filePart(1, 0, ByteArray(4 * MIB))
        store.add(storedMms(parts = listOf(picture, textRow(1, 16 * MIB), textRow(2, 16 * MIB))))

        assertEquals(0, write().end?.leftOutParts)
    }

    // The message would be refused by Android for that one row, so it is left, and not tried.
    @Test
    fun `a picture message with a text too long to add is counted by the run and by the restore`() {
        val parts = listOf(textRow(0, MOST_BODY_CHARS + 1))
        store.add(storedMms(parts = parts))
        store.add(storedSms())

        val made = write()

        assertEquals(1, made.end?.tooLong)
        assertEquals(0, made.end?.leftOutParts)
        val counts = preview(made).counts
        assertEquals(1, counts.toAdd)
        assertEquals(1, counts.skippedInFile[SkipReason.OVER_LIMIT])
        runBlocking { world.restore() }
        assertEquals(OperationState.DONE, runBlocking { world.state() })
        assertEquals(1, runBlocking { world.messages() }.size)
    }

    @Test
    fun `a long text kept in a file is counted by its characters`() {
        store.add(storedMms(id = 1, parts = listOf(fileText(0, MOST_BODY_CHARS + 1))))

        assertEquals(1, write().end?.tooLong)
    }

    @Test
    fun `a text at the limit is put back, in a file or not`() {
        store.add(storedMms(parts = listOf(textRow(0, MOST_BODY_CHARS), fileText(1, MOST_BODY_CHARS))))

        val made = write()

        assertEquals(0, made.end?.tooLong)
        assertEquals(1, preview(made).counts.toAdd)
    }
}
