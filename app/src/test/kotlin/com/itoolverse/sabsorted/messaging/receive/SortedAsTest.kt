package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertMark
import org.junit.Assert.assertEquals
import org.junit.Test

class SortedAsTest {
    // Moved first: the message is gone from the inbox, and the alert must say so.
    @Test
    fun theMoveToSpamIsSaidBeforeAScamAndACodeIsNeverMarked() {
        val both = SortedAs(isSpam = true, isWordSpam = true, isScam = true)

        assertEquals(AlertMark.MOVED_TO_SPAM, both.mark)
        assertEquals(AlertMark.POSSIBLE_SCAM, SortedAs(isScam = true).mark)
        assertEquals(AlertMark.POSSIBLE_SCAM, SortedAs(isSpam = true, isScam = true).mark)
        assertEquals(AlertMark.NONE, SortedAs(isSpam = true).mark)
        assertEquals(AlertMark.NONE, both.copy(isCode = true).mark)
    }
}
