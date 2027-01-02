package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.fake.TablesMessageStore
import com.itoolverse.sabsorted.messaging.send.Forgotten
import com.itoolverse.sabsorted.messaging.send.RESULT_CUT_OFF
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureForgetTest {
    private val phone = PictureWorld()

    @After
    fun close() = phone.close()

    // The print that a note holds is made of the row, and leaves this phone's own number out.
    private fun forgetTheOne(
        vararg to: String,
        own: OwnNumbers,
    ): Forgotten =
        runBlocking {
            phone.draft("made up words")
            phone.attach()
            phone.send(*to)
            phone.answer(0, RESULT_CUT_OFF)
            val id = checkNotNull(phone.sends().single().providerId)
            val row =
                TablesMessageStore(phone.android, phone.tables, MadePhone())
                    .all()
                    .single()
            phone.world.ownNumbers = own

            phone.world.sender.forget(MessageRef(MessageKind.MMS, id), printsOf(row, own).exact)
        }

    private fun assertNothingLeft() {
        assertEquals(0, phone.sends().size)
        assertEquals(emptySet<String>(), phone.fileNames())
    }

    @Test
    fun `a failed picture message is forgotten with its files`() {
        assertEquals(Forgotten.FORGOTTEN, forgetTheOne(ASHA, RAVI, own = OwnNumbers()))

        assertNothingLeft()
    }

    // The send's print holds every recipient. One of them turns out to be this phone, which the row's leaves out.
    @Test
    fun `one whose recipient is since known to be this phone is forgotten too`() {
        assertEquals(Forgotten.FORGOTTEN, forgetTheOne(ASHA, RAVI, own = OwnNumbers(listOf(RAVI))))

        assertNothingLeft()
    }
}
