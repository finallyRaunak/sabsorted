package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 10

/** What is heard, or not heard again, when Android is slow or has no place. */
class PosterLateTest {
    private val rig = AlertRig(LIMIT)

    private fun sounds(tag: String) = rig.android.sounds.count { it == tag }

    // A summary Android had no place for was not heard: it is not one of its two loud posts.
    @Test
    fun aSummaryPostedToAFullTrayIsStillToBeHeard() {
        val copies = (1..LIMIT).map { alert(it.toLong(), key = AlertKey.LastCopy("made-up", it)) }
        rig.post(*copies.toTypedArray())
        val first = alert(20)
        rig.poster.count(listOf(first.key to 20L), rig.done(first.key))
        rig.executor.runAll()

        rig.poster.remove(copies.first().key)
        rig.executor.runAll()

        assertEquals(1, sounds(SUMMARY_TAG))
    }

    @Test
    fun anOlderCodeNeverMakesANewerOneGiveWay() {
        val copies = (1..LIMIT - 1).map { alert(it.toLong(), key = AlertKey.LastCopy("made-up", it)) }
        val newer = code(30)
        rig.post(*copies.toTypedArray(), newer)

        rig.missed(code(20))

        assertTrue(rig.isShown(newer))
        assertEquals(emptyList<String>(), rig.android.cancels)
    }

    // The worker's step runs while a caller's post is in hand, which will take the last place.
    @Test
    fun aPlaceACallerIsFillingIsNotPostedInto() {
        val copies = (1..LIMIT - 1).map { alert(it.toLong(), key = AlertKey.LastCopy("made-up", it)) }
        rig.post(*copies.toTypedArray())
        rig.android.off.add("summary")
        val first = code(20, received = 20)
        val second = code(21, received = 21)
        var isLost = false
        rig.android.drops = { it == first.key.tag && !isLost.also { isLost = true } }
        rig.queue(listOf(first))
        rig.clock.advance(1_000)
        rig.android.beforePost = {
            if (it.tag == second.key.tag) {
                rig.android.beforePost = {}
                rig.executor.runAll()
            }
        }

        rig.post(second)

        assertNull(rig.android.droppedFull[second.key.tag])
        assertTrue(rig.isShown(second))
    }
}
