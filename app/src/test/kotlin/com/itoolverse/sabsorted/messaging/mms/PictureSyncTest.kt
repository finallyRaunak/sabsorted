package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.fake.TablesMessageStore
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A damaged row of a sent message and the one written anew, both there until the next start. */
class PictureSyncTest {
    @get:Rule
    val sync = SyncWorld()

    private val mirrored = mutableSetOf<MessageRef>()

    private fun mirror(phone: PictureWorld) =
        runBlocking {
            mirrored.forEach(sync.store::remove)
            mirrored.clear()
            TablesMessageStore(phone.android, phone.tables, MadePhone()).all().forEach {
                mirrored += sync.store.add(it)
            }
            sync.pass.run()
        }

    private fun derived() = runBlocking { sync.rows().map { it.providerId }.sorted() }

    @Test
    fun aSyncWhileBothRowsAreThereLeavesOneMessageAfterTheNextStart() {
        runBlocking { sync.import.run() }
        var point = 1
        var died = true
        var most = 0
        while (died) {
            PictureWorld().use { phone ->
                phone.draft("made up words")
                phone.attach()
                phone.send()
                phone.android.change("DELETE FROM part WHERE mid=${phone.rows().single().first} AND ct='image/jpeg'")
                phone.world.dieAt = phone.world.points + point
                died =
                    try {
                        phone.answer(0, RESULT_ACCEPTED)
                        false
                    } catch (ignored: Killed) {
                        true
                    }
                phone.world.dieAt = Int.MAX_VALUE
                mirror(phone)
                most = maxOf(most, derived().size)
                phone.restart()
                phone.restart()
                mirror(phone)

                assertEquals("rows at $point", 1, phone.rows().size)
                assertEquals("derived at $point", phone.rows().map { it.first }, derived())
            }
            point++
        }
        // The window was met.
        assertEquals(2, most)
    }
}
