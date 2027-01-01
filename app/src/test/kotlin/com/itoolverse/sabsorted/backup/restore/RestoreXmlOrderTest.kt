package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.backup.xml.mms
import com.itoolverse.sabsorted.backup.xml.smses
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.user.RestoreSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RestoreXmlOrderTest {
    @get:Rule
    internal val world = RestoreWorld()

    // Else the phone's message is not known again, and it is added a second time.
    @Test
    fun `parts written out of their order are the message that is on the phone`() =
        world.run {
            sync.store.add(storedMms(dateMs = TIME, parts = listOf(textPart(0, "First"), textPart(1, "Second"))))

            fun part(
                seq: Int,
                text: String,
            ) = "<part seq=\"$seq\" ct=\"text/plain\" text=\"$text\" />"
            val extra = "date=\"$TIME\" msg_box=\"1\" read=\"1\" m_type=\"132\""
            val addresses =
                com.itoolverse.sabsorted.backup.xml
                    .addr("+915550000001", 137)
            val xml = smses(mms(part(1, "Second") + part(0, "First"), addresses, extra))
            files.real = { XmlSource({ xml.byteInputStream() }, scratchFolder) }

            assertEquals(0, counts(RestoreSource.XML).toAdd)
        }
}
