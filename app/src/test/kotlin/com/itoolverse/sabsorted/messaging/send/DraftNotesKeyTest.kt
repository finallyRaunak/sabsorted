package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

private const val WAIT_MS = 200L

/** A quick reply asks for a print outside the send lock. */
class DraftNotesKeyTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun twoThreadsThatAskFirstGetOneKey() {
        var other: Thread? = null
        var printOfOther: String? = null
        lateinit var notes: DraftNotes
        val files =
            object : SafeFiles() {
                override fun write(
                    file: File,
                    text: String,
                ) {
                    if (other == null) {
                        // Asks while the first key is being written; it waits, or makes a key of its own.
                        other = thread { printOfOther = notes.hash("x") }.also { it.join(WAIT_MS) }
                    }
                    super.write(file, text)
                }

                override fun sync(path: File) = Unit
            }
        notes = DraftNotes(folder.root, files)

        val print = notes.hash("x")
        other?.join()

        assertEquals(print, printOfOther)
    }
}
