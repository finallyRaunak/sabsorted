package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val HOUR_MS = 3_600_000L

class ReplyJournalTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var now = 10 * HOUR_MS
    private var isFull = false

    private val files =
        object : SafeFiles() {
            override fun write(
                file: File,
                text: String,
            ) {
                check(!isFull) { "made up failure" }
                super.write(file, text)
            }

            override fun sync(path: File) = Unit
        }

    private val journal by lazy { ReplyJournal(folder.root, DraftNotes(folder.root), files) { now } }
    private val file get() = File(folder.root, "quick_replies")

    @Test
    fun aNoteTakesThePlaceOfAnOlderOneOfTheSame() {
        journal.begin("a", stamp(now))
        journal.begin("b", stamp(now + 1))
        journal.begin("a", stamp(now + 2))

        assertEquals(stamp(now + 2), journal.stampOf("a"))
        assertEquals(2, file.readLines().size)
        journal.done("a")
        assertNull(journal.stampOf("a"))
        assertEquals(stamp(now + 1), journal.stampOf("b"))
    }

    // Written before a note had an id: its date still counts, and no send has the id it is given.
    @Test
    fun aNoteWithoutAnIdIsStillRead() {
        journal.begin("a", stamp(now))
        file.writeText(file.readText().substringBeforeLast(' ') + "\n")

        val read = journal.stampOf("a")

        assertEquals(now, read?.dateMs)
        assertTrue(read!!.id < 0)
    }

    private fun stamp(dateMs: Long) = ReplyStamp(dateMs, dateMs + 1)

    @Test
    fun aNoteOlderThanAnHourIsNone() {
        journal.begin("a", stamp(now))

        now += HOUR_MS + 1

        assertNull(journal.stampOf("a"))
    }

    @Test
    fun whereANoteCannotBeWrittenNoneIsKept() {
        journal.begin("a", stamp(now))
        isFull = true

        journal.begin("a", stamp(now + 1))

        assertFalse(file.exists())
    }

    @Test
    fun whereANoteCannotBeRemovedNoneIsKept() {
        journal.begin("a", stamp(now))
        journal.begin("b", stamp(now))
        isFull = true

        journal.done("a")

        assertFalse(file.exists())
    }

    @Test
    fun aFileThatCannotBeReadIsDeleted() {
        journal.begin("a", stamp(now))
        file.writeBytes(byteArrayOf(-1, -2, 0x20, -3))

        journal.done("a")

        assertFalse(file.exists())
    }
}
