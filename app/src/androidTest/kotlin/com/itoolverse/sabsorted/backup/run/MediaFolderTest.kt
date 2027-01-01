package com.itoolverse.sabsorted.backup.run

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.Q)
class MediaFolderTest {
    private val folder = MediaFolder(InstrumentationRegistry.getInstrumentation().targetContext.contentResolver)

    @Test
    fun aFileIsMadeWrittenShownFoundAndRemoved() {
        val name = "sabsorted-backup-made-up-${System.nanoTime()}.ssbak"
        val file = checkNotNull(folder.create(name))
        folder.write(file.uri)!!.use { it.write(byteArrayOf(1, 2, 3)) }
        assertArrayEquals(byteArrayOf(1, 2, 3), folder.open(file.uri)!!.use { it.readBytes() })

        assertTrue(checkNotNull(folder.list()).single { it.file.uri == file.uri }.file.isPending)

        val shown = folder.publish(file)

        assertNotNull(shown)
        val listed = checkNotNull(folder.list()).single { it.file.name == checkNotNull(shown).name }
        assertEquals(3L, listed.size)
        assertFalse(listed.file.isPending)
        // Under another name it is left alone.
        assertTrue(folder.remove(file.uri, "another.ssbak"))
        assertNotNull(folder.open(file.uri)?.use { it.read() })
        assertTrue(folder.remove(file.uri, checkNotNull(shown).name))
        assertNull(checkNotNull(folder.list()).firstOrNull { it.file.name == shown.name })
    }
}
