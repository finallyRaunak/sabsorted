package com.itoolverse.sabsorted.backup.run

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** In the app's own cache, so that no storage permission is needed. */
@RunWith(AndroidJUnit4::class)
class PlainFolderTest {
    private val directory =
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "plain-folder-test")
    private var isAllowed = true
    private val folder = PlainFolder(directory) { isAllowed }

    @After
    fun removeAll() {
        directory.deleteRecursively()
    }

    @Test
    fun aFileIsMadeWrittenFoundAndRemovedAndNeverWrittenOver() {
        val name = "sabsorted-backup-made-up.ssbak"
        val file = checkNotNull(folder.create(name))
        folder.write(file.uri).use { it.write(byteArrayOf(1, 2, 3)) }
        assertNull(folder.create(name))
        assertArrayEquals(byteArrayOf(1, 2, 3), folder.open(file.uri).use { it.readBytes() })
        assertEquals(3L, checkNotNull(folder.list()).single().size)
        assertTrue(folder.publish(file) != null)

        isAllowed = false
        assertFalse(folder.remove(file.uri, name))
        isAllowed = true
        assertTrue(folder.remove(file.uri, name))
        assertNull(folder.publish(file))
    }
}
