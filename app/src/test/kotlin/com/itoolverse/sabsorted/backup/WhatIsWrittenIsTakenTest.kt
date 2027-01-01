package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.FileProblem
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
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    @Test
    fun `senders and chats are each held to what a restore takes of one kind`() {
        val senders = List(MOST_CHOICES + 1) { BackupRecord.SenderNote("made-up-$it", "blocked", 1) }
        val chats = List(MOST_CHOICES + 2) { BackupRecord.ChatNote("made-up-$it", pinnedAt = 1) }

        val made = write(senders + chats)

        assertEquals(3, made.written.choicesLeftOut)
        preview(made)
    }

    private fun namesOf(made: Made): List<String> {
        val names = mutableListOf<String>()
        runBlocking {
            BackupReader().read({ made.bytes.inputStream() }, Unlock.None) {
                when (it) {
                    is BackupRecord.SpamNote -> names += it.value
                    is BackupRecord.SenderNote -> names += it.senderKey
                    is BackupRecord.CorrectionNote -> names += it.senderKey
                    is BackupRecord.ChatNote -> names += it.chatKey
                    else -> Unit
                }
            }
        }
        return names
    }

    @Test
    fun `removed rules are dropped before active ones`() {
        val removed = List(MOST_CHOICES) { BackupRecord.SpamNote("word", "old-$it", 1, removedAt = 2) }

        val made = write(removed + BackupRecord.SpamNote("word", "active", 3))

        assertEquals(1, made.written.choicesLeftOut)
        val names = namesOf(made)
        assertTrue("active" in names)
        // Those that stay stand as they were given.
        assertEquals(List(MOST_CHOICES - 1) { "old-$it" } + "active", names)
    }

    @Test
    fun `senders and active rules take the room before chats and removed rules`() {
        val long = longText(1_000_000)
        val chats = List(4) { BackupRecord.ChatNote("chat-$it$long", pinnedAt = 1) }
        val removed = List(2) { BackupRecord.SpamNote("word", "old-$it$long", 1, removedAt = 2) }
        val senders = List(3) { BackupRecord.SenderNote("sender-$it$long", "blocked", 1) }
        val gone = BackupRecord.CorrectionNote("gone$long", "people", 1, removedAt = 2)
        val rules = List(3) { BackupRecord.SpamNote("word", "rule-$it$long", 1) }

        val made = write(chats + removed + senders + gone + rules)

        // Room for seven: every sender and active rule, and one chat.
        val kept = namesOf(made).map { it.substringBefore("aaa") }
        assertEquals(7, kept.size)
        assertEquals(6, kept.count { it.startsWith("sender-") || it.startsWith("rule-") })
        assertEquals(1, kept.count { it.startsWith("chat-") })
    }

    /** Rules of [chars] characters in all, each within one record. "word" is counted too. */
    private fun rules(chars: Long) =
        spam(1, chars = (chars / 2).toInt() - 4) + spam(1, chars = (chars - chars / 2).toInt() - 4)

    // Rules may fill all but what is kept for the settings, to the last character.
    @Test
    fun `rules to the last character of their room are written, and one more is not`() {
        val room = MOST_CHOICE_CHARS - 256_000

        assertEquals(0, write(rules(room)).written.choicesLeftOut)
        assertEquals(1, write(rules(room + 1)).written.choicesLeftOut)
    }

    @Test
    fun `settings to the last character a restore takes are written, and one more fails the run`() {
        val filled = rules(MOST_CHOICE_CHARS - 256_000)
        // The name of the value is counted too.
        val most = 256_000 - "signature".length
        preview(write(filled + settings(most)))

        val refused = assertThrows(BackupFileException::class.java) { write(filled + settings(most + 1)) }

        assertEquals(FileProblem.OVER_LIMIT, refused.problem)
    }
}
