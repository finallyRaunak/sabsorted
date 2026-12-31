package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 10
private const val SLOW_MS = 10_000L

/** Which call, or which word of the person's, is about which alert; and what may make a sound. */
class PosterCallOrderTest {
    private val rig = AlertRig(LIMIT)
    private val first = alert(1)

    private fun sounds(tag: String) = rig.android.sounds.count { it == tag }

    private fun heard(alert: NewAlert) = rig.android.posting(alert.key.tag)!!.heard

    private fun duringPost(work: () -> Unit) {
        rig.android.beforePost = {
            rig.android.beforePost = {}
            work()
        }
    }

    @Test
    fun theWordOfASwipeDoesNotCancelACodeFoundSince() {
        rig.post(first)
        val word = heard(first)
        rig.android.dismiss(first.key.tag)
        rig.post(code(1))

        rig.poster.dismissed(first.key.tag, word)
        rig.executor.runAll()

        assertTrue(rig.isShown(first))
        assertEquals(2, sounds(first.key.tag))
    }

    @Test
    fun theWordOfTheAlertShownNowIsTaken() {
        rig.post(first)
        rig.post(code(1))

        rig.poster.dismissed(first.key.tag, heard(first))

        assertFalse(rig.android.holds(first.key.tag))
    }

    // Posted again with the same content between the swipe and its word, it goes again with the word.
    @Test
    fun aRepeatOfTheSameContentKeepsTheStampAndTheCancel() {
        rig.post(first)
        val word = heard(first)
        rig.android.dismiss(first.key.tag)
        rig.poster.post(first, rig.done(first.key))

        rig.poster.dismissed(first.key.tag, word)

        assertFalse(rig.android.holds(first.key.tag))
    }

    @Test
    fun aSilentUpdateKeepsTheStamp() {
        rig.post(first)
        val word = heard(first)
        rig.poster.update(first)
        rig.executor.runAll()

        rig.poster.dismissed(first.key.tag, word)

        assertFalse(rig.android.holds(first.key.tag))
    }

    @Test
    fun inANewProcessTheWordIsComparedWithTheListedAlert() {
        rig.post(first)
        val word = heard(first)
        rig.restart()
        rig.clock.advance(1)
        rig.missed(code(1))
        rig.restart()

        rig.poster.dismissed(first.key.tag, word)

        assertTrue(rig.android.holds(first.key.tag))

        rig.poster.dismissed(first.key.tag, heard(first))

        assertFalse(rig.android.holds(first.key.tag))
    }

    @Test
    fun aProblemToldAgainIsNotCancelledByTheWordOfTheLast() {
        val key = AlertKey.Problem(ProblemKind.UNSENT, 7)
        rig.poster.problem(key, null)
        val word = rig.android.posting(key.tag)!!.heard
        rig.clock.advance(1)
        rig.android.dismiss(key.tag)
        rig.poster.problem(key, null)

        rig.poster.dismissed(key.tag, word)
        rig.executor.runAll()

        assertTrue(rig.android.holds(key.tag))
    }

    @Test
    fun anUpdateWithACodeMakesNoSound() {
        rig.post(first)

        rig.poster.update(code(1))
        rig.executor.runAll()

        assertEquals(1, sounds(first.key.tag))
        assertTrue(
            rig.android
                .list()
                .single()
                .isCode,
        )
    }

    @Test
    fun anUpdateOfOneAndroidLostLeavesItItsSound() {
        var isLost = false
        rig.android.drops = { !isLost.also { isLost = true } }
        rig.queue(listOf(first))

        rig.poster.update(code(1))
        rig.executor.runAll()

        assertEquals(1, sounds(first.key.tag))
    }

    @Test
    fun aSummaryThatIsSlowToShowSoundsTwiceAtMost() {
        rig.poster.count(listOf(first.key to 1L), rig.done(first.key))
        rig.executor.runAll()
        rig.android.changeDelay = { if (it == SUMMARY_TAG) SLOW_MS else 0 }

        rig.poster.count(listOf(alert(2).key to 2L), rig.done(alert(2).key))
        rig.executor.runAll()

        assertEquals(1 + 2, sounds(SUMMARY_TAG))
    }

    @Test
    fun aSummaryNeverListedIsPostedLoudTwiceWhileCodesGoOnArriving() {
        rig.android.drops = { it == SUMMARY_TAG }
        var next = 1L
        rig.clock.onPause = {
            if (next < 30) {
                next++
                rig.poster.count(listOf(alert(next).key to next), rig.done(alert(next).key))
            }
        }
        rig.poster.count(listOf(first.key to 1L), rig.done(first.key))

        rig.executor.runAll()

        val loud = rig.android.posts.count { it.tag == SUMMARY_TAG && it.sound }
        assertTrue("posted loud $loud times", loud <= 2)
    }

    // The removal was called first; its cancel is over before the post of the second call lands.
    @Test
    fun aRemovalOvertakenByAPostLeavesNothingListedAndUnseen() {
        rig.android.onCancel = {
            rig.android.onCancel = {}
            // The cancel is over before the post lands: here it finds nothing, and the post comes after it.
            rig.android.dismiss(it)
            rig.poster.post(first, rig.done(first.key))
        }

        rig.poster.remove(first.key)
        rig.executor.runAll()

        assertTrue(rig.isShown(first))
        assertTrue(rig.isSeen(first))
    }

    // As above, with the cancel landing after the post: it has to come back, and without a second noise.
    @Test
    fun aCancelThatTakesALaterPostDownHasItPostedAgainQuietly() {
        rig.post(first)
        rig.android.onCancel = {
            rig.android.onCancel = {}
            rig.poster.post(code(1), rig.done(first.key))
        }

        rig.poster.remove(first.key)
        rig.executor.runAll()

        assertTrue(rig.isShown(first))
        assertEquals(2, sounds(first.key.tag))
    }

    @Test
    fun removedWhileItWasPostedItIsGoneAsThePostReturns() {
        duringPost { rig.poster.remove(first.key) }

        rig.poster.post(first, rig.done(first.key))

        assertFalse(rig.android.holds(first.key.tag))
    }

    @Test
    fun theWordOfASwipeTakesDownWhatWasPostedMeanwhile() {
        rig.post(first)
        val word = heard(first)

        rig.poster.dismissed(first.key.tag, word)

        assertFalse(rig.android.holds(first.key.tag))
    }

    @Test
    fun aCodeACallerHasInHandIsNotSoundedByASecondCallAsNew() {
        rig.post(first)
        duringPost { rig.poster.post(code(1), rig.done(first.key)) }

        rig.post(code(1))

        assertEquals(2, sounds(first.key.tag))
    }
}
