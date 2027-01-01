package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.restore.manifest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// The same for rules, list entries, chats and settings.
internal class ChoicesWrittenAreTakenTest : WrittenFileWorld() {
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
    fun `senders take the room before rules in force`() {
        val long = longText(1_000_000)
        val rules = List(5) { BackupRecord.SpamNote("word", "rule-$it$long", 1) }
        val senders = List(5) { BackupRecord.SenderNote("sender-$it$long", "blocked", 1) }

        val made = write(rules + senders)

        val kept = namesOf(made).map { it.substringBefore("aaa") }
        assertEquals(5, kept.count { it.startsWith("sender-") })
        assertEquals(2, kept.count { it.startsWith("rule-") })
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
