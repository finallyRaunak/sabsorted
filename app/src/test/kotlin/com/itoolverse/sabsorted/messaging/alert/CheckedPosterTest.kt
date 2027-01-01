package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.alert.AlertEnd.HELD_BACK
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.NOT_ALLOWED
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.NOT_SHOWING
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.SHOWING
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CheckedPosterTest {
    private val rig = AlertRig()

    @Test
    fun aMessageIsSeenOnlyOnceItsAlertIsListed() {
        rig.android.delay = { 300 }
        val alert = alert(1)

        rig.poster.post(alert, rig.done(alert.key))

        assertEquals(1, rig.android.posts.size)
        assertNull(rig.end(alert))
        assertEquals(0, rig.marks.writes)

        rig.clock.onPause = { if (!rig.isShown(alert)) assertFalse(rig.isSeen(alert)) }
        rig.executor.runAll()

        assertEquals(SHOWING, rig.end(alert))
        assertTrue(rig.isSeen(alert))
        assertEquals(listOf(alert.key.tag), rig.android.sounds)
    }

    @Test
    fun aPostDoesNotWaitForAConfirmationUnderWay() {
        val waiting = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        rig.android.delay = { 300 }
        rig.clock.onPause = {
            waiting.countDown()
            goOn.await(5, TimeUnit.SECONDS)
        }
        val first = alert(1)
        val second = code(2)
        rig.poster.post(first, rig.done(first.key))
        val background = thread { rig.executor.runAll() }
        assertTrue(waiting.await(5, TimeUnit.SECONDS))

        val start = System.nanoTime()
        rig.poster.post(second, rig.done(second.key))
        val took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)

        assertTrue("took $took ms", took < 300)
        assertEquals(2, rig.android.posts.size)
        goOn.countDown()
        background.join()
        rig.executor.runAll()
        assertEquals(SHOWING, rig.end(second))
    }

    @Test
    fun doneIsToldOnceWhenThePortCannotPost() {
        rig.android.failsToPost = true
        val alert = alert(1)

        rig.post(alert)

        assertEquals(listOf(NOT_SHOWING), rig.ends[alert.key.tag])
        assertFalse(rig.isSeen(alert))
    }

    @Test
    fun doneIsToldOnceWhenAndroidCannotBeAsked() {
        rig.android.failsToList = true
        val alert = alert(1)

        rig.post(alert)

        assertEquals(listOf(NOT_SHOWING), rig.ends[alert.key.tag])
        assertFalse(rig.isSeen(alert))
    }

    @Test
    fun doneIsToldOnceWhenTheMarkCannotBeWritten() {
        rig.marks.onSet = { _, _ -> error("made-up failure") }
        val alert = alert(1)

        rig.post(alert)

        assertEquals(listOf(SHOWING), rig.ends[alert.key.tag])
        assertFalse(rig.isSeen(alert))
    }

    @Test
    fun theSameAlertPostedTwiceTellsBoth() {
        val alert = alert(1)

        rig.poster.post(alert, rig.done(alert.key))
        rig.poster.post(alert, rig.done(alert.key))
        rig.executor.runAll()

        assertEquals(listOf(SHOWING, SHOWING), rig.ends[alert.key.tag])
    }

    @Test
    fun whatThePhoneDoesNotAllowWritesNothing() {
        rig.android.off.add("other")
        val alert = alert(1)

        rig.post(alert)

        assertEquals(NOT_ALLOWED, rig.end(alert))
        assertEquals(0, rig.marks.writes)
        assertTrue(rig.android.posts.isEmpty())
    }

    @Test
    fun oneHeldBackOnPurposeIsSeenWithoutAnAlert() {
        val alert = alert(1, way = AlertWay.HOLD_BACK)

        rig.post(alert)

        assertEquals(HELD_BACK, rig.end(alert))
        assertTrue(rig.isSeen(alert))
        assertTrue(rig.android.posts.isEmpty())
    }

    @Test
    fun aLastCopyIsPostedForABlockedSenderWithoutASound() {
        val alert = alert(1, way = AlertWay.HOLD_BACK, key = AlertKey.LastCopy("made-up", 1))

        rig.post(alert)

        assertEquals(SHOWING, rig.end(alert))
        assertTrue(rig.isShown(alert))
        assertTrue(rig.android.sounds.isEmpty())
        assertEquals(0, rig.marks.writes)
    }

    @Test
    fun aMissedAlertThatIsListedAlreadyMakesNoSound() {
        val alert = alert(1)
        rig.post(alert)

        rig.restart()
        rig.missed(alert)

        assertEquals(listOf(SHOWING, SHOWING), rig.ends[alert.key.tag])
        assertEquals(listOf(alert.key.tag), rig.android.sounds)
    }

    @Test
    fun aCodeFoundLateSoundsAgainOnTheCodesChannel() {
        val before = alert(1)
        val after = code(1)
        rig.post(before)
        rig.android.shedUpdates = 1

        rig.poster.post(after, rig.done(after.key))
        rig.executor.runAll()

        assertTrue(
            rig.android
                .list()
                .single()
                .isCode,
        )
        assertEquals(listOf(SHOWING, SHOWING), rig.ends[after.key.tag])
        assertEquals(2, rig.android.sounds.size)
    }

    @Test
    fun anUpdateMakesNoSoundChangesOnlyWhatIsThereAndIsTriedAgainWhenShed() {
        val alert = alert(1)
        rig.poster.update(alert)
        rig.executor.runAll()
        assertTrue(rig.android.posts.isEmpty())
        rig.post(alert)
        rig.android.shedUpdates = 1

        rig.poster.update(alert)
        rig.executor.runAll()

        val update = rig.android.posts.last()
        assertEquals(3, rig.android.posts.size)
        assertEquals(1, rig.android.sounds.size)
        assertEquals(
            update.stamp,
            rig.android
                .list()
                .single()
                .stamp,
        )
    }

    @Test
    fun removingMarksNothing() {
        val alert = alert(1)
        rig.post(alert)
        val writes = rig.marks.writes

        assertTrue(rig.poster.isShowing(alert.key))
        rig.poster.remove(alert.key)
        rig.executor.runAll()

        assertFalse(rig.poster.isShowing(alert.key))
        assertEquals(writes, rig.marks.writes)
    }

    @Test
    fun theOldAlertGoesOnlyOnceTheNewOneIsThere() {
        val held = alert(1, key = AlertKey.Held("made-up"))
        val row = alert(2)
        rig.post(held)
        rig.android.delay = { 300 }
        rig.android.onCancel = { assertTrue(rig.isShown(row)) }

        rig.poster.replace(held.key, row, rig.done(row.key))
        rig.executor.runAll()

        assertEquals(SHOWING, rig.end(row))
        assertFalse(rig.isShown(held))
    }

    @Test
    fun theOldAlertStaysWhenTheNewOneCannotShow() {
        val held = alert(1, key = AlertKey.Held("made-up"))
        val row = code(2)
        rig.post(held)
        rig.android.off.add("codes")

        rig.poster.replace(held.key, row, rig.done(row.key))
        rig.executor.runAll()

        assertEquals(NOT_ALLOWED, rig.end(row))
        assertTrue(rig.isShown(held))
    }

    @Test
    fun aChatHasOneHeaderWhichGoesWithItsLastAlertOnly() {
        val first = alert(1, chat = "made-up")
        val second = alert(2, chat = "made-up")
        rig.post(first, second)

        assertEquals(setOf(first.key.tag, second.key.tag, "CHAT:groupmade-up"), rig.android.tags)

        rig.poster.remove(first.key)
        rig.executor.runAll()
        assertEquals(setOf(second.key.tag, "CHAT:groupmade-up"), rig.android.tags)

        rig.poster.remove(second.key)
        rig.executor.runAll()
        assertTrue(rig.android.tags.isEmpty())
    }

    @Test
    fun aProblemIsToldAndMarksNothing() {
        val key = AlertKey.Problem(ProblemKind.UNSENT, 7)

        rig.poster.problem(key, "made-up")
        rig.executor.runAll()

        assertEquals(setOf(key.tag), rig.android.tags)
        assertEquals(0, rig.marks.writes)
    }
}
