package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AlertKeyTest {
    private val sms = MessageRef(MessageKind.SMS, 12)

    @Test
    fun anIdUsedAgainGivesAnotherTag() {
        assertEquals("SMS:12:1000", AlertKey.Row(sms, 1_000).tag)
        assertNotEquals(AlertKey.Row(sms, 1_000).tag, AlertKey.Row(sms, 1_001).tag)
        assertEquals("MMS:12:1000", AlertKey.Row(MessageRef(MessageKind.MMS, 12), 1_000).tag)
    }

    @Test
    fun eachOtherKindHasATagOfItsOwn() {
        assertEquals("HELD:a1", AlertKey.Held("a1").tag)
        assertEquals("LAST:a1:2", AlertKey.LastCopy("a1", 2).tag)
        assertEquals("UNSENT:7", AlertKey.Problem(ProblemKind.UNSENT, 7).tag)
    }
}
