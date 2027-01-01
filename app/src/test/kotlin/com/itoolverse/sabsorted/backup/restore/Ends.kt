// The made-up phone and file of the tests that end a restore at every step.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.data.fake.storedSms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

private val PHOTO = byteArrayOf(5, 6, 7, 8)

internal fun RestoreWorld.fill() {
    sync.store.clear()
    sync.store.add(storedSms(1, body = "Made-up message 1", dateMs = TIME + 1_000))
    file(
        sms(1),
        sms(2, box = FileBox.SENT),
        mms(3, listOf(text(0, "Made-up words"), picturePart(1, PHOTO))),
        chunk(3, 1, PHOTO),
        BackupRecord.MessageNote(n = 2, starredAt = TIME),
        BackupRecord.MessageNote(n = 1, binAt = TIME),
    )
}

internal suspend fun RestoreWorld.outcome(): List<Any> {
    val notes =
        sync
            .allNotes()
            .map { listOf(it.exactPrint, it.starredAt, it.binAt != null).toString() }
            .sorted()
    return listOf(phoneContent(), notes, checkNotNull(state()))
}

internal suspend fun RestoreWorld.begun() {
    fill()
    assertTrue(engine.begin(look(), withSettings = false))
}

/** Ends at the database steps [first], [first] + 2 and so on, as all of them are too slow for one class. */
internal fun RestoreWorld.endAtEveryOther(first: Int) {
    run {
        begun()
        sync.keep("begun")
        engine.goOn()
        val clean = outcome()

        var at = first - 2
        do {
            at += 2
            sync.back("begun")
            fill()
            adding = FakeAddingStore(sync.store) { sync.phone.ready }
            restart()
            sync.driver.dieAt = sync.driver.steps + at
            runCatching { engine.goOn() }
            val isDone = !sync.driver.died
            restart()

            engine.goOn()
            sync.pass.run()

            assertEquals("ended at database step $at", clean, outcome())
        } while (!isDone)
    }
}
