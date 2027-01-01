// What a restore is offered of the files this install's own runs made, by the records those runs write.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.restore.BackupFinder
import com.itoolverse.sabsorted.data.fake.Died
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BackupOfferedTest {
    @get:Rule
    val w = BackupWorld()

    private fun offered() =
        runBlocking {
            BackupFinder(w.folder, Dispatchers.Unconfined, { w.records() })
                .find()
                .newestFirst
                .map { it.file.uri }
        }

    @Test
    fun aFileShownAndNotYetSaidToBeGoodIsNotOffered() {
        assertEquals(RunEnd.Done, w.nextDay())
        val good = w.newest()
        // Ends at the first database step after the file is shown, so that its record stays unverified.
        w.folder.step = {
            if (it == "after publish") w.driver.dieAt = 0
            if (w.driver.died && it != "after publish") throw Died()
        }

        runCatching { w.nextDay() }
        w.start()

        assertEquals(2, w.folder.files.size)
        assertEquals(1, w.records().count { it.verifiedAt == null })
        assertEquals(listOf(good), offered())
    }

    @Test
    fun aGoodFileOfARunIsOfferedNewestFirst() {
        assertEquals(RunEnd.Done, w.nextDay())
        val older = w.newest()
        assertEquals(RunEnd.Done, w.nextDay())

        assertEquals(listOf(w.newest(), older), offered())
    }
}
