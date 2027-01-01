package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.file.Written
import com.itoolverse.sabsorted.backup.restore.Looked
import com.itoolverse.sabsorted.backup.restore.RestoreWorld
import com.itoolverse.sabsorted.backup.restore.manifest
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.StoredPart
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream

private const val MIB = 1024 * 1024

private class Made(
    val bytes: ByteArray,
    val written: Written,
    val end: ContentEnd.Done?,
)

// At each limit and one beyond it: what the writer writes, the reader reads back and the restore takes.
class WhatIsWrittenIsTakenTest {
    @get:Rule
    internal val world = RestoreWorld()

    @get:Rule
    val folder = TemporaryFolder()

    private val store = FakeMessageStore()
    private val content = FakeContent()

    private fun write(extra: List<BackupRecord> = emptyList()): Made {
        val out = ByteArrayOutputStream()
        var end: ContentEnd? = null
        val written =
            BackupWriter(out, Protection.None, 1, "made-up").use { writer ->
                writer.write(manifest())
                val phone =
                    PhoneContent(store, content, FakeUnsent(), { OwnNumbers() }, folder.root.resolve("spool"))
                end =
                    runBlocking {
                        phone.messages { message ->
                            writer.write(message.record)
                            message.parts.forEach { part ->
                                part.open().use { writer.part(message.record.n, part.index, part.size, it) }
                            }
                        }
                    }
                extra.forEach(writer::write)
                writer.finish()
            }
        return Made(out.toByteArray(), written, end as ContentEnd.Done)
    }

    // As a run reads its file back, and then as a restore looks into it.
    private fun preview(made: Made): Looked.Ready {
        val reader = BackupReader()
        var records = 0
        val end = runBlocking { reader.read({ made.bytes.inputStream() }, Unlock.None) { records++ } }
        assertEquals(made.written.messages, (end as ReadEnd.Complete).messages)
        assertEquals(made.written.records, records)
        world.files.real = { reader.source({ made.bytes.inputStream() }, Unlock.None) }
        return runBlocking { world.look() } as Looked.Ready
    }

    private fun longText(chars: Int) = "a".repeat(chars)

    private fun textRow(
        place: Int,
        chars: Int,
    ): StoredPart {
        content.plainPart(1, place)
        return StoredPart(place, "text/plain", longText(chars), chars.toLong(), null, content.rowId(1, place))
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
        val parts = listOf(textRow(0, 16 * MIB), textRow(1, 16 * MIB))
        store.add(storedMms(parts = parts))

        val made = write()

        assertEquals(0, made.end?.leftOutParts)
        assertEquals(1, preview(made).counts.toAdd)
    }

    @Test
    fun `a text beyond what a restore holds of one message is left out and counted`() {
        // The last is over the room for texts within the record, so it goes in chunks too.
        val parts = listOf(textRow(0, 16 * MIB), textRow(1, 16 * MIB), textRow(2, 300 * 1024), textRow(3, 5))
        store.add(storedMms(parts = parts))

        val made = write()

        assertEquals(1, made.end?.leftOutParts)
        val counts = preview(made).counts
        assertEquals(1, counts.toAdd)
        assertEquals(1, counts.leftOutParts)
    }

    private fun spam(
        count: Int,
        chars: Int = 5,
    ) = List(count) { BackupRecord.SpamNote("word", longText(chars), it.toLong()) }

    private fun settings(chars: Int) = BackupRecord.Settings(mapOf("signature" to longText(chars)))

    @Test
    fun `as many rules as a restore takes are all written`() {
        val made = write(spam(MOST_CHOICES))

        assertEquals(0, made.written.choicesLeftOut)
        preview(made)
    }

    @Test
    fun `one rule more than a restore takes is left out and counted`() {
        val chats = listOf(BackupRecord.ChatNote("made-up", pinnedAt = 1))
        val made = write(spam(MOST_CHOICES + 1) + chats)

        assertEquals(1, made.written.choicesLeftOut)
        // The manifest, as many rules as are taken, the chat and END.
        assertEquals(MOST_CHOICES + 3, made.written.records)
        preview(made)
    }

    @Test
    fun `rules of too many characters are left out, and the file is still taken whole`() {
        // Each is 1,000,004 characters with its type.
        val made = write(spam(9, chars = 1_000_000) + settings(1_000))

        assertEquals(2, made.written.choicesLeftOut)
        preview(made)
    }

    @Test
    fun `room is kept for the settings after the rules`() {
        val made = write(spam(79, chars = 100_000) + spam(2, chars = 40_000) + settings(200_000))

        preview(made)
    }
}
