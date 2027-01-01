package com.itoolverse.sabsorted.messaging.hand

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class InHandTest {
    private val inHand = InHand()
    private val ref = MessageRef(MessageKind.SMS, 7)

    private fun takenElsewhere(): Hand {
        lateinit var hand: Hand
        thread { hand = inHand.take() }.join()
        return hand
    }

    @Test
    fun aSavedMessageIsHeldUntilReleased() {
        val hand = inHand.take()
        assertFalse(inHand.holds(ref))

        hand.savedAs(ref)
        assertTrue(inHand.holds(ref))
        assertFalse(inHand.holds(MessageRef(MessageKind.MMS, 7)))

        hand.release()
        assertFalse(inHand.holds(ref))
    }

    @Test
    fun aMessageNotYetSavedIsToldApart() {
        assertFalse(inHand.hasUnsaved)
        val saved = inHand.take()
        val dropped = inHand.take()
        assertTrue(inHand.hasUnsaved)

        saved.savedAs(ref)
        assertTrue(inHand.hasUnsaved)

        dropped.release()
        assertFalse(inHand.hasUnsaved)
    }

    @Test
    fun releasingTwiceLeavesOtherHandsAlone() {
        val first = takenElsewhere()
        takenElsewhere()

        first.release()
        first.release()

        assertFalse(inHand.awaitEmpty(0))
    }

    @Test
    fun awaitingEndsWhenTheLastHandIsReleased() {
        val hand = takenElsewhere()
        val release = thread { hand.release() }

        assertTrue(inHand.awaitEmpty(LONG_MS))
        release.join()
    }

    @Test
    fun awaitingGivesUpAtTheLimit() {
        takenElsewhere()

        assertFalse(inHand.awaitEmpty(SHORT_MS))
    }

    @Test
    fun anInterruptedThreadStillWaitsAndStaysInterrupted() {
        takenElsewhere()
        Thread.currentThread().interrupt()

        assertFalse(inHand.awaitEmpty(SHORT_MS))
        assertTrue(Thread.interrupted())
    }

    private companion object {
        const val SHORT_MS = 50L
        const val LONG_MS = 4_000L
    }

    @Test
    fun whatWaitsForARefIsCalledOnceNoHandHoldsIt() {
        val inHand = InHand()
        val ref = MessageRef(MessageKind.SMS, 1)
        var calls = 0
        assertFalse(inHand.afterRelease(ref) { calls++ })

        val first = inHand.take().apply { savedAs(ref) }
        val second = inHand.take().apply { savedAs(ref) }
        assertTrue(inHand.afterRelease(ref) { calls++ })
        first.release()
        assertEquals(0, calls)
        second.release()
        second.release()

        assertEquals(1, calls)
    }

    @Test
    fun aCallbackThatThrowsStopsNeitherTheNextNorTheRelease() {
        val hand = inHand.take()
        hand.savedAs(ref)
        var isCalled = false
        inHand.afterRelease(ref) { error("made-up failure") }
        inHand.afterRelease(ref) { isCalled = true }

        hand.release()

        assertTrue(isCalled)
        assertFalse(inHand.holds(ref))
    }
}
