package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SLOW_MS = 2_000L

/** Each of these went wrong once, or could. */
class PosterLawsTest {
    private val rig = AlertRig(25)

    private fun sounds(alert: NewAlert) = rig.android.sounds.count { it == alert.key.tag }

    /** Android has no place left and the worker has not run: [code] was dropped. */
    private fun dropped(): NewAlert {
        rig.queue(rig.ordinary(1L..rig.android.limit.toLong()))
        val code = code(100, received = 100)
        rig.queue(listOf(code))
        assertFalse(rig.android.holds(code.key.tag))
        return code
    }

    private fun assertTold(alert: NewAlert) {
        assertTrue("not listed", rig.isShown(alert))
        assertEquals("noises", 1, sounds(alert))
        assertTrue("not seen", rig.isSeen(alert))
    }

    @Test
    fun aNewCodeIsTakenAtOnceWhileTheNotesAreSlow() {
        for (limit in listOf(25, 50)) {
            val rig = AlertRig(limit)
            rig.post(*rig.ordinary(1L..limit * 2L).toTypedArray())
            val code = code(1_000, received = 1_000)
            var wasTaken: Boolean? = null
            rig.marks.onSet = { _, _ ->
                if (wasTaken == null) {
                    wasTaken = false
                    rig.poster.post(code, rig.done(code.key))
                    wasTaken = rig.android.holds(code.key.tag)
                }
                rig.clock.pause(SLOW_MS)
            }

            rig.poster.count((200L..239L).map { alert(it).key to it }) {}
            rig.executor.runAll()

            assertEquals("limit $limit", true, wasTaken)
        }
    }

    // More than the places kept free came at once, so Android dropped it: it still comes before the other notes.
    @Test
    fun aCodeAfterABurstDoesNotWaitForAllTheSlowNotes() {
        rig.post(*rig.ordinary(1L..19).toTypedArray())
        rig.queue(rig.ordinary(300L..339L))
        val code = code(1_000, received = 1_000)
        val posted = rig.clock.now()
        var listed: Long? = null

        fun look() {
            if (listed == null && rig.isShown(code)) listed = rig.clock.now()
        }
        rig.marks.onSet = { _, _ ->
            look()
            rig.clock.pause(SLOW_MS)
        }
        rig.clock.onPause = ::look
        rig.android.onCancel = { look() }
        rig.queue(listOf(code))

        rig.executor.runAll()
        look()

        val took = (listed ?: Long.MAX_VALUE) - posted
        assertTrue("listed after $took ms", took <= 5 * SLOW_MS)
    }

    @Test
    fun aPostMakesNoLookAtTheList() {
        val before = rig.android.listCalls

        rig.queue(listOf(alert(1), code(2)))

        assertEquals(before, rig.android.listCalls)
    }

    @Test
    fun updatingBeforeItIsListedLosesNoSound() {
        val code = dropped()

        rig.poster.update(code)
        rig.executor.runAll()

        assertTold(code)
    }

    @Test
    fun aMissedAlertPostedBeforeTheListingLosesNoSound() {
        val code = dropped()

        rig.poster.postMissed(code, rig.done(code.key))
        rig.executor.runAll()

        assertTold(code)
        assertEquals(2, rig.ends.getValue(code.key.tag).size)
    }

    @Test
    fun aPlaceTakenByAnotherLeavesTheCodeNeitherSilentNorLeftOut() {
        rig.post(*(1L..25).map { code(it, received = it) }.toTypedArray())
        val code = code(100, received = 100)
        val other = alert(101, received = 101)
        var isTaken = false
        rig.android.onCancel = {
            if (!isTaken) {
                isTaken = true
                // Gone already when the other one reaches Android, just ahead of anything posted again.
                rig.android.dismiss(it)
                rig.poster.post(other, rig.done(other.key))
            }
        }

        rig.queue(listOf(code))
        rig.executor.runAll()

        assertTrue(isTaken)
        assertTold(code)
    }

    @Test
    fun aRemovedAlertPostedAgainIsListedAndSeen() {
        val alert = alert(1)
        rig.post(alert)
        rig.poster.remove(alert.key)
        rig.executor.runAll()
        rig.ends.clear()

        rig.post(alert)

        assertTrue(rig.isShown(alert))
        assertEquals(AlertEnd.SHOWING, rig.end(alert))
    }

    @Test
    fun aDroppedHeaderTakesNoPlace() {
        rig.android.drops = { it.startsWith(HEADER_PREFIX) }
        val alerts = rig.ordinary(1L..19) { if (it <= 2) "made-up" else null }

        rig.post(*alerts.toTypedArray())

        assertTrue(alerts.all(rig::isShown))
        assertTrue(rig.android.cancels.isEmpty())
    }

    @Test
    fun oneAlertOfAChatHasNoHeader() {
        rig.post(alert(1, chat = "made-up"))

        assertEquals(setOf("SMS:1:1"), rig.android.tags)
    }

    @Test
    fun noAlertGivesWayForAHeader() {
        val alerts = rig.ordinary(1L..19) { "chat ${(it - 1) / 2}" }

        rig.post(*alerts.toTypedArray())

        assertTrue(alerts.all(rig::isShown))
        assertTrue(rig.android.size <= rig.room)
    }

    @Test
    fun anErrorInOneAnswerLosesNoOther() {
        var told = 0
        rig.poster.post(alert(1)) { throw AssertionError("made-up error") }
        rig.poster.post(alert(2)) { told++ }
        rig.poster.post(alert(3)) { told++ }

        runCatching { rig.executor.runAll() }
        runCatching { rig.executor.runAll() }

        assertEquals(2, told)
    }
}
