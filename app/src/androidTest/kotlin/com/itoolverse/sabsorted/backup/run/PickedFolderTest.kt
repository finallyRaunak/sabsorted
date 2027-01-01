package com.itoolverse.sabsorted.backup.run

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

private const val NOT_GRANTED = "content://com.android.externalstorage.documents/tree/primary%3AMadeUp"

/** Only what needs no grant: a lasting right to a folder comes from Android's picker alone. */
@RunWith(AndroidJUnit4::class)
class PickedFolderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun withNoFolderNothingIsReadyOrListed() {
        val folder = PickedFolder(context) { null }

        assertFalse(folder.isPicked)
        assertFalse(folder.isReady())
        assertNull(folder.list())
        assertNull(folder.create("sabsorted-backup-made-up.ssbak"))
    }

    @Test
    fun aFolderWithoutAGrantIsNotTakenAndNotReady() {
        val folder = PickedFolder(context) { NOT_GRANTED }

        assertFalse(folder.take(NOT_GRANTED))
        assertFalse(folder.isReady())
        assertNull(folder.list())
    }
}
