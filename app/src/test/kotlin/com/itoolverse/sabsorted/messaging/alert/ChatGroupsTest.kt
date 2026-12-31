package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.SafeFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

private const val CHAT = "+910000000001"

/** The name is asked for where an alert is posted: it must neither throw there nor wait for a write. */
class ChatGroupsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val waiting = mutableListOf<Runnable>()

    @Test
    fun aNewKeyIsKeptLaterAndNotByTheCaller() {
        val path = folder.root.resolve("key")

        val name = KeyedChatGroups(path, later = { waiting.add(it) }).of(CHAT)

        assertFalse(path.exists())
        waiting.forEach(Runnable::run)
        assertTrue(path.exists())
        assertEquals(name, KeyedChatGroups(path, later = { waiting.add(it) }).of(CHAT))
    }

    @Test
    fun aKeyThatCannotBeKeptStillNamesTheChat() {
        val files =
            object : SafeFiles() {
                override fun write(
                    file: File,
                    text: String,
                ): Unit = throw IOException("made-up failure")
            }
        val groups = KeyedChatGroups(folder.root.resolve("key"), files, later = { it.run() })

        assertEquals(groups.of(CHAT), groups.of(CHAT))
    }

    @Test
    fun aKeyThatCannotBeReadOrHandedOnThrowsNothing() {
        val groups = KeyedChatGroups(folder.newFolder("key"), later = { error("made-up refusal") })

        assertEquals(groups.of(CHAT), groups.of(CHAT))
    }
}
