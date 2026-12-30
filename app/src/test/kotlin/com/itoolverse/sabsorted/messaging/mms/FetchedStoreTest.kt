package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.FetchedContent
import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.WaitingNotice
import com.itoolverse.sabsorted.data.store.WrittenRow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FetchedStoreTest {
    private val world = DownloadWorld()
    private val store =
        com.itoolverse.sabsorted.messaging.fake
            .fakeFetchedStore(world.tables, world.phone)

    @After
    fun close() = world.close()

    private fun content() =
        FetchedContent(
            sender = LAB_SENDER,
            to = listOf("+915550000009"),
            cc = emptyList(),
            subject = "नमस्ते",
            dateSeconds = START_MS / 1_000,
            sentAtSeconds = null,
            subId = 1,
            parts =
                listOf(
                    FetchedPart("text/plain", "Hi".toByteArray(), "Hi", name = "a.txt"),
                    FetchedPart("image/jpeg", byteArrayOf(1, 2, 3), null, contentId = "<b>"),
                ),
            chat = setOf(LAB_SENDER),
        )

    private fun <T> rows(answer: StoreAnswer<T>) = (answer as StoreAnswer.Rows).value

    private fun written(): Long {
        val id = store.insertDraft(content(), "w1")
        assertTrue(store.fill(id, content()))
        return id
    }

    @Test
    fun aDraftIsHiddenUntilItMovesWhole() {
        val id = written()

        assertEquals(listOf(WrittenRow(id, isInbox = false)), rows(store.written("w1")))
        assertTrue(store.isWhole(id, content()))
        assertTrue(store.moveToInbox(id, "w1", seen = true))
        assertEquals(listOf(WrittenRow(id, isInbox = true)), rows(store.written("w1")))

        val message = world.inbox().single()
        assertFalse(message.isRead)
        assertEquals("Hi", message.body)
        assertEquals("नमस्ते", message.subject)
        assertEquals(LAB_SENDER, message.sender)
        assertEquals(listOf(2L, 3L), message.parts.map { it.byteLength })
    }

    @Test
    fun aDraftWithSomethingMissingIsNotWhole() {
        val bare = store.insertDraft(content(), "w1")

        assertFalse(store.isWhole(bare, content()))
        world.tables.refusedParts = 1
        assertFalse(store.fill(bare, content()))
        assertFalse(store.isWhole(bare, content()))
    }

    @Test
    fun aPartCutShortIsNotWhole() {
        val id = written()
        world.android.change("UPDATE part SET data=x'01' WHERE ct='image/jpeg'")

        assertFalse(store.isWhole(id, content()))
    }

    @Test
    fun aMessageInTheInboxIsNeverDeletedAsADraft() {
        val id = written()
        store.moveToInbox(id, "w1", seen = false)

        store.deleteDraft(id, "w1")

        assertEquals(1, world.inbox().size)
    }

    @Test
    fun aNoticeIsDeletedOnlyWhileItIsStillThatOne() {
        world.notice("T1")
        val notice = rows(store.notices()).single()
        val other =
            WaitingNotice(notice.id, notice.dateSeconds, "T2", notice.contentLocation, null, 1, null, true)

        // The other one is not there, which is all a delete says; this one stays.
        assertTrue(store.deleteNotice(other))
        assertEquals(1, world.notices().size)
        assertTrue(store.deleteNotice(notice))
        assertEquals(0, world.notices().size)
        assertTrue(store.deleteNotice(notice))
    }

    @Test
    fun withoutTheRoleNothingIsReadOrWritten() {
        world.notice()
        val notice = rows(store.notices()).single()
        world.phone.ready = false

        assertEquals(StoreAnswer.NoAccess, store.notices())
        assertEquals(0L, store.insertDraft(content(), "w1"))
        assertFalse(store.deleteNotice(notice))
        world.phone.ready = true
        assertEquals(1, world.all().size)
    }
}
