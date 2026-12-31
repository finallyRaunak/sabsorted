package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import org.junit.Assert.assertEquals
import org.junit.Test

/** A crafted file can name millions of recipients in a few megabytes: they are not all to be kept. */
class RecipientLimitTest {
    private fun read(recipients: Int) =
        readMms(retrievedMessage(PLAIN to byteArrayOf(65), to = List(recipients) { "+1555${1_000_000 + it}" }))
            as MmsRead.Retrieved

    @Test
    fun oneMoreThanTheLimitIsAllThatIsCollected() {
        assertEquals(100, read(100).to.size)
        assertEquals(101, read(101).to.size)
        assertEquals(101, read(5_000).to.size)
    }
}
