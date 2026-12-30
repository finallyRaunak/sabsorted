package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SENDER = "+91 00000 12345"
private const val TEXT = "Made-up message."
private const val DATE = 1_700_000_000_000L
private const val SENT = DATE - 2_000L

class AndroidReceiveStoreTest {
    private val android = FakeReceiveTables()
    private var ready = true
    private var accessThrows = false
    private var onTables: () -> Unit = {}
    private var failingKind: MessageKind? = null
    private var addressesFail = false

    private val access =
        object : SmsAccess {
            override fun isReady(): Boolean {
                check(!accessThrows)
                return ready
            }
        }

    private val tables =
        object : ReceiveTables by android.tables {
            override fun messages(kind: MessageKind): RowSource {
                onTables()
                check(kind != failingKind)
                return android.tables.messages(kind)
            }

            override fun addresses(mmsId: Long): RowSource {
                check(!addressesFail)
                return android.tables.addresses(mmsId)
            }

            override fun insert(sms: NewSms): Long {
                onTables()
                return android.tables.insert(sms)
            }

            override fun setSeen(
                kind: MessageKind,
                seen: Boolean,
                selection: String,
            ): Int {
                onTables()
                return android.tables.setSeen(kind, seen, selection)
            }
        }

    private val store = AndroidReceiveStore(access, tables)

    private fun sms(
        sender: String? = SENDER,
        body: String = TEXT,
        sentAtMs: Long? = SENT,
        subId: Int? = 1,
        arrivedAtMs: Long = DATE,
    ) = NewSms(sender, body, arrivedAtMs, sentAtMs, subId)

    private fun smsRef(id: Long) = MessageRef(MessageKind.SMS, id)

    private fun mmsRef(id: Long) = MessageRef(MessageKind.MMS, id)

    private fun row(vararg values: Pair<String, Any?>): Long {
        val usual = mapOf("address" to SENDER, "body" to TEXT, "date" to DATE, "date_sent" to SENT, "sub_id" to 1)
        return android.addSms(*(usual + values).toList().toTypedArray())
    }

    private fun found(
        sms: NewSms = sms(),
        sinceMs: Long = DATE,
    ) = (store.findSms(sms, sinceMs) as StoreAnswer.Rows).value.map { it.id }

    private fun unseen(
        sinceMs: Long = DATE,
        aboveId: Long? = null,
    ) = MessageKind.entries.flatMap { unseenOf(it, sinceMs, aboveId) }

    private fun unseenOf(
        kind: MessageKind,
        sinceMs: Long = DATE,
        aboveId: Long? = null,
    ) = (store.unseen(kind, sinceMs, aboveId) as StoreAnswer.Rows).value

    private fun <T> throwing(): T = throw OutOfMemoryError()

    @Test
    fun setSeenMarksAndUnmarksAndLeavesReadAlone() {
        val id = row()

        assertTrue(store.setSeen(smsRef(id), DATE, true))
        assertEquals(1L, android.number(MessageKind.SMS, id, "seen"))
        assertEquals(0L, android.number(MessageKind.SMS, id, "read"))

        assertTrue(store.setSeen(smsRef(id), DATE, false))
        assertEquals(0L, android.number(MessageKind.SMS, id, "seen"))
    }

    @Test
    fun setSeenAsksForIdAndDateTogether() {
        val old = row()
        android.remove(MessageKind.SMS, old)
        val new = row("date" to DATE + 1)

        assertEquals(old, new)
        assertFalse(store.setSeen(smsRef(old), DATE, true))
        assertEquals(0L, android.number(MessageKind.SMS, new, "seen"))
    }

    @Test
    fun aPictureMessageIsMarkedByItsIdAndItsSecond() {
        val id = android.addMms("date" to DATE / 1_000)
        val report = android.addMms("date" to DATE / 1_000, "m_type" to 134)

        assertFalse(store.setSeen(mmsRef(id), DATE + 1_000, true))
        assertTrue(store.setSeen(mmsRef(id), DATE, true))
        assertFalse(store.setSeen(mmsRef(report), DATE, true))
        assertEquals(1L, android.number(MessageKind.MMS, id, "seen"))
        assertEquals(0L, android.number(MessageKind.MMS, id, "read"))
    }

    @Test
    fun withoutTheRoleNothingIsWritten() {
        val id = row()
        ready = false

        assertFalse(store.setSeen(smsRef(id), DATE, true))
        assertEquals(0L, android.number(MessageKind.SMS, id, "seen"))
    }

    @Test
    fun anInsertIsTriedWithoutAskingForTheRole() {
        ready = false
        accessThrows = true

        val id = store.insert(sms())

        assertTrue(id > 0)
        assertEquals(DATE, android.number(MessageKind.SMS, id, "date"))
        assertEquals(0L, android.number(MessageKind.SMS, id, "seen"))
    }

    @Test
    fun aRefusedOrThrownInsertGivesZero() {
        android.refuses = true
        assertEquals(0L, store.insert(sms()))

        onTables = { throwing() }
        assertEquals(0L, store.insert(sms()))
    }

    @Test
    fun nothingThrows() {
        val id = row()
        val broken = {
            assertFalse(store.setSeen(smsRef(id), DATE, true))
            assertFalse(store.isRepeat(smsRef(id + 1), sms()))
            assertNull(store.creatorOf(smsRef(id)))
        }

        onTables = { throwing() }
        broken()
        assertTrue(store.findSms(sms(), DATE) === StoreAnswer.Failed)
        assertTrue(store.unseen(MessageKind.SMS, DATE) === StoreAnswer.Failed)

        onTables = {}
        accessThrows = true
        broken()
        assertTrue(store.findSms(sms(), DATE) === StoreAnswer.Failed)
        assertTrue(store.unseen(MessageKind.SMS, DATE) === StoreAnswer.Failed)
    }

    @Test
    fun readsWithoutAccessSaySo() {
        row()
        ready = false

        assertTrue(store.findSms(sms(), DATE) === StoreAnswer.NoAccess)
        assertTrue(store.unseen(MessageKind.SMS, DATE) === StoreAnswer.NoAccess)
        assertNull(store.creatorOf(smsRef(1)))
        assertFalse(store.isRepeat(smsRef(2), sms()))
    }

    @Test
    fun accessLostDuringAReadIsNoAnswer() {
        row()
        onTables = { ready = false }

        assertTrue(store.findSms(sms(), DATE) === StoreAnswer.NoAccess)
        ready = true
        assertTrue(store.unseen(MessageKind.SMS, DATE) === StoreAnswer.NoAccess)
    }

    @Test
    fun findSmsMatchesEveryFieldExactly() {
        val same = row()
        val later = row("date" to DATE + 5)
        row("date" to DATE - 1)
        row("address" to "+91 00000 54321")
        row("body" to "made-up message.")
        row("body" to "$TEXT ")
        row("date_sent" to SENT + 1)
        row("sub_id" to 2)
        row("type" to 2)

        assertEquals(listOf(same, later), found().sorted())
    }

    @Test
    fun findSmsMatchesWhatItInserted() {
        val bare = sms(sender = null, body = "It's 'quoted'", sentAtMs = null, subId = null)
        val id = store.insert(bare)

        assertEquals(listOf(id), found(bare))
        assertEquals(listOf(id), found(sms(sender = null, body = "It's 'quoted'", sentAtMs = 0, subId = null)))
        assertEquals(emptyList<Long>(), found(sms(sender = null, body = "It's 'quoted'", subId = null)))
    }

    @Test
    fun aRepeatIsAnotherSeenRowWithTheSameSenderTextAndSentTime() {
        val first = row("seen" to 1, "sub_id" to 2, "date" to DATE - 90_000_000)

        assertTrue(store.isRepeat(smsRef(first + 1), sms()))
        assertFalse(store.isRepeat(smsRef(first), sms()))
        assertFalse(store.isRepeat(smsRef(first + 1), sms(sender = "+91 00000 54321")))
        assertFalse(store.isRepeat(smsRef(first + 1), sms(body = "Other made-up text.")))
        assertFalse(store.isRepeat(smsRef(first + 1), sms(sentAtMs = SENT + 1)))
    }

    @Test
    fun anUnseenRowOrAMissingSentTimeIsNoRepeat() {
        row()
        row("seen" to 1, "date_sent" to 0)

        assertFalse(store.isRepeat(smsRef(9), sms()))
        assertFalse(store.isRepeat(smsRef(9), sms(sentAtMs = 0)))
        assertFalse(store.isRepeat(smsRef(9), sms(sentAtMs = null)))
    }

    @Test
    fun unseenGivesTheUnseenAndUnreadOfTheInboxSinceThen() {
        val id = row("creator" to "made.up.app")
        row("seen" to 1)
        row("read" to 1)
        row("type" to 2)
        row("date" to DATE - 1)
        val picture = android.addMms("date" to DATE / 1_000, "sub_id" to 2, from = SENDER)
        val notice = android.addMms("date" to DATE / 1_000, "m_type" to 130, "date_sent" to SENT / 1_000)
        android.addMms("date" to DATE / 1_000, "seen" to 1)
        android.addMms("date" to DATE / 1_000, "read" to 1)
        android.addMms("date" to DATE / 1_000, "msg_box" to 2)
        android.addMms("date" to DATE / 1_000, "m_type" to 134)
        android.addMms("date" to DATE / 1_000 - 1)

        // The floor inside a second still takes a picture message of that second.
        val rows = unseen().associateBy { it.ref }
        assertEquals(setOf(smsRef(id), mmsRef(picture), mmsRef(notice)), rows.keys)
        assertEquals(setOf(mmsRef(picture), mmsRef(notice)), unseen(sinceMs = DATE + 999).map { it.ref }.toSet())

        rows.getValue(smsRef(id)).let {
            assertEquals(listOf(SENDER, TEXT), listOf(it.sender, it.body))
            assertEquals(listOf<Any?>(DATE, SENT, 1), listOf(it.dateMs, it.sentMs, it.subId))
            assertEquals("made.up.app", it.creator)
        }
        rows.getValue(mmsRef(picture)).let {
            assertEquals(listOf(SENDER, null), listOf(it.sender, it.body))
            assertEquals(listOf<Any?>(DATE, null, 2), listOf(it.dateMs, it.sentMs, it.subId))
        }
        rows.getValue(mmsRef(notice)).let {
            assertEquals(listOf(null, SENT, null), listOf(it.sender, it.sentMs, it.subId))
        }
    }

    @Test
    fun unseenKeepsARowSentSinceThenThoughItIsDatedEarlier() {
        val id = row("date" to 1_000L, "date_sent" to DATE)
        val picture = android.addMms("date" to 1, "date_sent" to DATE / 1_000)

        assertEquals(setOf(smsRef(id), mmsRef(picture)), unseen().map { it.ref }.toSet())
    }

    @Test
    fun creatorIsReadFromEitherStore() {
        val id = store.insert(sms())
        val picture = android.addMms("creator" to "made.up.app")

        assertEquals("com.itoolverse.sabsorted", store.creatorOf(smsRef(id)))
        assertEquals("made.up.app", store.creatorOf(mmsRef(picture)))
        assertNull(store.creatorOf(smsRef(id + 1)))
    }

    @Test
    fun aFoundRowTellsItsArrivalAndWhetherItIsSeen() {
        val first = row("seen" to 1)
        val second = row("date" to DATE + 5)

        val rows = (store.findSms(sms(), DATE) as StoreAnswer.Rows).value.sortedBy { it.id }

        assertEquals(listOf(first, second), rows.map { it.id })
        assertEquals(listOf(DATE, DATE + 5), rows.map { it.dateMs })
        assertEquals(listOf(true, false), rows.map { it.isSeen })
    }

    @Test
    fun anSmsSavedWithNoSimIsFoundAgain() {
        val noSim = sms(subId = null)
        val id = store.insert(noSim)

        assertEquals(1L, android.number(MessageKind.SMS, id, "sub_id"))
        assertEquals(listOf(id), found(noSim))
        assertEquals(listOf(id), found(sms(subId = 1)))
        assertEquals(emptyList<Long>(), found(sms(subId = 2)))
    }

    @Test
    fun aRowAboveTheIdIsUnseenWhateverItsDate() {
        val before = row("date" to 1_000L, "date_sent" to 0)
        val after = row("date" to 1_000L, "date_sent" to 0)
        row("date" to 1_000L, "date_sent" to 0, "seen" to 1)
        row("date" to 1_000L, "date_sent" to 0, "read" to 1)
        row("date" to 1_000L, "date_sent" to 0, "type" to 2)
        val recent = android.addSms("date" to DATE)
        val old = android.addMms("date" to 1)
        val picture = android.addMms("date" to 1)
        android.addMms("date" to 1, "m_type" to 134)

        val sms = unseenOf(MessageKind.SMS, aboveId = before).map { it.ref.id }
        assertEquals(setOf(after, recent), sms.toSet())
        assertEquals(listOf(picture), unseenOf(MessageKind.MMS, aboveId = old).map { it.ref.id })
        assertEquals(listOf(recent), unseenOf(MessageKind.SMS).map { it.ref.id })
    }

    @Test
    fun aPictureStoreThatFailsCostsTheSmsNothing() {
        val id = row()
        failingKind = MessageKind.MMS

        assertEquals(listOf(id), unseenOf(MessageKind.SMS).map { it.ref.id })
        assertTrue(store.unseen(MessageKind.MMS, DATE) === StoreAnswer.Failed)
    }

    @Test
    fun aPictureRowWhoseAddressCannotBeReadIsStillGiven() {
        val id = android.addMms("date" to DATE / 1_000, from = SENDER)
        addressesFail = true

        val row = unseenOf(MessageKind.MMS).single()

        assertEquals(mmsRef(id), row.ref)
        assertNull(row.sender)
    }
}
