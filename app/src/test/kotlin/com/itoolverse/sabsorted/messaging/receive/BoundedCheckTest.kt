package com.itoolverse.sabsorted.messaging.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class BoundedCheckTest {
    @Test
    fun aCheckThatThrowsGivesNothing() {
        assertNull(BoundedCheck().run<String> { error("made-up failure") })
    }

    @Test
    fun aCheckThatDoesNotComeBackIsGivenUpAndHoldsNoOther() {
        val never = CountDownLatch(1)
        val checks = BoundedCheck(limitMs = 100)

        val first =
            checks.run {
                // Goes on through the cancel, as a check that does not look for one would.
                while (never.count > 0) runCatching { never.await() }
                "late"
            }

        assertNull(first)
        assertEquals("next", checks.run { "next" })
        never.countDown()
    }

    @Test
    fun anInterruptLeftOnTheThreadDoesNotEndTheCheckAndStays() {
        Thread.currentThread().interrupt()

        assertEquals("done", BoundedCheck().run { "done" })
        assertTrue(Thread.interrupted())
    }
}
