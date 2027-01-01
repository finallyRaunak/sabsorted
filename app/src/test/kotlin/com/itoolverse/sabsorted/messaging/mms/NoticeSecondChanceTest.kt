package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.receive.NOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MOST_STEPS = 60
private val UNREADABLE = byteArrayOf(0x8C.toByte(), 0x82.toByte(), 0x05)
private val DELIVERY_REPORT = byteArrayOf(0x8C.toByte(), 0x86.toByte())

/** The second announcement of a picture notice, which saves it when the delivery died. */
class NoticeSecondChanceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val world by lazy { NoticeWorld(folder.root) }

    /** Ends the process before each step of the delivery in turn, and once after the last. */
    private fun atEachStep(run: (NoticeWorld, String) -> Unit) {
        var steps = 0
        do {
            val world = NoticeWorld(folder.newFolder())
            world.stepsLeft = steps
            run(world, "ended before step $steps")
            steps++
        } while (world.deaths > 0 && steps < MOST_STEPS)
        assertTrue("too few steps: $steps", steps in 5 until MOST_STEPS)
    }

    private fun NoticeWorld.assertKeptOnceAndAlerted(where: String) {
        assertEquals("$where: copies", 1, copies)
        assertTrue("$where: silent", sounds.isNotEmpty())
        assertTrue("$where: rang ${sounds.size} times", sounds.size <= 1 + deaths)
        assertFalse("$where: still in hand", process.isAnyInHand)
    }

    @Test
    fun whereverTheDeliveryEndsTheNoticeIsKeptOnceAndAlerted() =
        atEachStep { world, where ->
            world.deliver()
            world.announce()
            world.start()
            world.start()
            world.assertKeptOnceAndAlerted(where)
        }

    @Test
    fun soWhenTheStoreTakesNoNotice() =
        atEachStep { world, where ->
            world.failsInserts = true
            world.deliver()
            world.announce()
            world.failsInserts = false
            world.start()
            world.start()
            world.assertKeptOnceAndAlerted(where)
            assertEquals(where, 1, world.waiting)
        }

    @Test
    fun aNoticeFetchedBeforeTheSecondAnnouncementDoesNotComeBack() =
        atEachStep { world, where ->
            world.deliver()
            world.fetch()
            world.announce()
            world.fetch()
            world.start()
            assertEquals("$where: copies", 1, world.copies)
            assertEquals("$where: messages", 1, world.messages)
            assertTrue("$where: silent", world.sounds.isNotEmpty())
        }

    @Test
    fun theOrdinaryCaseAddsNoInsertAndNoAlert() {
        world.deliver()
        world.process.events.clear()

        world.announce()

        assertEquals(emptyList<String>(), world.process.events.filter { it != "floor" })
        assertEquals(1, world.inserts)
        assertEquals(1, world.posted.size)
        assertFalse(world.process.isAnyInHand)
    }

    @Test
    fun aHeldOneAndAnUnreadableOneAreLeftAloneInThisProcess() {
        world.failsInserts = true
        world.deliver()
        world.deliver(UNREADABLE)
        world.failsInserts = false
        world.process.events.clear()

        world.announce()
        world.announce(UNREADABLE)

        assertEquals(emptyList<String>(), world.process.events)
        assertEquals(2, world.held.size)
    }

    @Test
    fun aNoticeNeverDeliveredIsSavedAndAlerted() {
        world.announce()

        assertEquals(1, world.waiting)
        assertEquals(
            AlertContent.PICTURE_WAITING,
            world.posted
                .single()
                .content,
        )
    }

    @Test
    fun aClearNoToTheRoleSavesNothingAndNoAnswerCountsAsYes() {
        world.announce(role = { false })
        assertEquals(0, world.copies)
        assertFalse(world.process.isAnyInHand)

        world.announce(role = { error("made-up failure") })
        assertEquals(1, world.copies)
    }

    @Test
    fun aRowOfAnEarlierProcessIsNotSavedAgainButIsSeenTo() {
        world.deliver()
        world.restart()

        world.announce()

        assertEquals(1, world.inserts)
        assertEquals(1, world.posted.size)
        assertEquals(listOf<MessageRef?>(MessageRef(MessageKind.MMS, 1)), world.process.followed)
        assertFalse(world.process.isAnyInHand)
    }

    @Test
    fun aRowLeftWithNoSenderIsGivenIt() {
        world.android.refusesAddresses = true
        world.deliver()
        world.android.refusesAddresses = false
        world.restart()

        world.announce()

        assertEquals(listOf("137 $LAB_SENDER 106"), world.android.addressesOf(1))
        assertEquals(1, world.copies)
    }

    @Test
    fun aHeldOrUnreadableNoticeOfAnEarlierProcessIsNotSavedAgain() {
        world.failsInserts = true
        world.deliver()
        world.deliver(UNREADABLE)
        world.restart()
        world.failsInserts = false

        world.announce()
        world.announce(UNREADABLE)

        assertEquals(2, world.held.size)
        assertEquals(0, world.waiting)
        assertEquals(listOf<MessageRef?>(null, null), world.process.followed)

        world.announce(UNREADABLE + 0x01)
        assertEquals(3, world.held.size)

        // The same bytes on the other SIM are another notice.
        world.announce(UNREADABLE, subId = 3)
        assertEquals(4, world.held.size)
    }

    @Test
    fun aNoticeAlreadyFetchedIsNotSavedAgainAfterARestart() {
        world.deliver()
        world.fetch()
        world.restart()

        world.announce()

        assertEquals(1, world.inserts)
        assertEquals(0, world.waiting)
        assertEquals(listOf<MessageRef?>(MessageRef(MessageKind.MMS, 2)), world.process.followed)
    }

    @Test
    fun anotherNoticeAtTheSameAddressOrOnAnotherSimIsSaved() {
        world.deliver()
        world.fetch()
        world.restart()

        world.announce(noticeBytes('X'))
        world.announce(subId = 3)

        assertEquals(2, world.waiting)
    }

    @Test
    fun aMessageFetchedLongAgoIsNoAnswer() {
        world.deliver()
        world.fetch()
        world.android.change("UPDATE pdu SET date=date-601")
        world.restart()

        world.announce()

        assertEquals(1, world.waiting)
    }

    // A draft carries what the notice said too, and is not yet the message.
    @Test
    fun aHalfWrittenDraftIsNoAnswer() {
        world.deliver()
        world.fetch()
        world.android.change("UPDATE pdu SET msg_box=3 WHERE m_type=132")
        world.restart()

        world.announce()

        assertEquals(1, world.waiting)
    }

    @Test
    fun aRepeatFromTheNetworkIsRememberedToo() {
        world.deliver()
        world.restart()
        world.deliver()
        val followed = world.process.followed.toList()

        world.announce()

        assertEquals(followed, world.process.followed)
    }

    @Test
    fun aLookUpThatFailsSaves() {
        world.deliver()
        world.fetch()
        world.restart()
        world.android.failsPictureQueries = true

        world.announce()

        world.android.failsPictureQueries = false
        assertEquals(1, world.waiting)
    }

    @Test
    fun aLastCopyIsReplacedAndNotDoubled() {
        world.failsInserts = true
        world.process.broken.add("held")
        world.deliver()

        world.announce()

        val (first, second) = world.posted.map { it.key as AlertKey.LastCopy }
        assertEquals(first.tag, second.tag)
        assertEquals(1, world.sounds.distinct().size)
    }

    @Test
    fun aMessageTheDownloadWroteIsKnownForItsNotice() =
        DownloadWorld().use { download ->
            download.fetch(download.notice())
            download.answer(LAB_RETRIEVED)
            download.sent()
            assertEquals(0, download.notices().size)
            val notice = Notice("T1", PLACE, LAB_SENDER, null, 1, null, null)
            val id =
                download
                    .inbox()
                    .single()
                    .ref.id
            val row = download.android.query("SELECT ct_l, retr_txt, retr_txt_cs, resp_txt FROM pdu WHERE _id=$id")

            assertEquals(listOf(PLACE, "T1"), listOf(row.single().text("ct_l"), row.single().text("retr_txt")))
            assertEquals(106L, row.single().number("retr_txt_cs"))
            // Android's own reader of a message throws on a row that has this one.
            assertNull(row.single().text("resp_txt"))

            val found = download.pictures.findArrived(notice, START_MS - MINUTE) as StoreAnswer.Rows

            assertEquals(listOf(id), found.value)
        }

    @Test
    fun aNoticeThatHadExpiredAsItArrivedIsStillFound() {
        val notice = Notice("T1", PLACE, LAB_SENDER, null, 2, 1, null)
        world.pictures.insertNotice(notice, NOW)

        assertEquals(listOf(1L), (world.pictures.findArrived(notice, NOW) as StoreAnswer.Rows).value)
    }

    @Test
    fun whatIsNoNoticeDoesNothing() {
        world.deliver(DELIVERY_REPORT)
        world.restart()

        world.announce(DELIVERY_REPORT)

        assertEquals(0, world.copies)
        assertEquals(0, world.posted.size)
        assertEquals(emptyList<MessageRef?>(), world.process.followed)
        assertFalse(world.process.isAnyInHand)
    }
}
