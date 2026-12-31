package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.AndroidSendStore
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidSendStoreTest : SendStoreContract() {
    private val table = SqliteSmsTable()
    private var ready = true
    private val access =
        object : SmsAccess {
            override fun isReady() = ready
        }
    override val store = AndroidSendStore(table, access)

    @After
    fun close() = table.connection.close()

    override fun boxOf(id: Long): MessageBox? =
        when (table.text("SELECT type FROM sms WHERE _id=$id")) {
            "2" -> MessageBox.SENT
            "3" -> MessageBox.DRAFT
            "4" -> MessageBox.OUTBOX
            "5" -> MessageBox.FAILED
            else -> null
        }

    override fun loseAccess() {
        ready = false
    }

    override fun leaveDraft(sms: OutgoingSms): Long {
        table.run(
            "INSERT INTO sms (address, body, date, type) VALUES (?, ?, ?, 3)",
            listOf(sms.address, sms.body, sms.dateMs),
        )
        return table.number("SELECT last_insert_rowid()")
    }

    override fun loseTheInsertAnswer() {
        table.throwsAfterInsert = true
    }

    @Test
    fun anInsertedRowIsReadAndSeenWithItsDateAndSim() {
        val id = store.insertFailed(sms())

        assertEquals(1L, table.number("SELECT read FROM sms WHERE _id=$id"))
        assertEquals(1L, table.number("SELECT seen FROM sms WHERE _id=$id"))
        assertEquals(5_000L, table.number("SELECT date FROM sms WHERE _id=$id"))
        assertEquals(1L, table.number("SELECT sub_id FROM sms WHERE _id=$id"))
    }

    // Android would put the default SIM where none is written, and the row would not be found again.
    @Test
    fun noSimIsWrittenAsNoSim() {
        val id = store.insertFailed(sms(subId = null))

        assertEquals("-1", table.text("SELECT sub_id FROM sms WHERE _id=$id"))
    }

    @Test
    fun aMadeUpAddressOrAThrowIsARefusal() {
        for (answer in listOf("0", "-1", "made-up", "")) {
            table.answersInsertWith = answer
            assertEquals(answer, 0L, store.insertFailed(sms()))
        }
        table.answersInsertWith = null
        table.throws = true

        assertEquals(0L, store.insertFailed(sms()))
    }

    @Test
    fun deleteNamesIdDateAddressAndText() {
        val id = store.insertFailed(sms(body = ""))

        store.delete(ref(id), sms(body = ""))

        val (selection, arguments) = table.deletions.single()
        assertEquals("_id=$id AND date=5000 AND address=? AND (body IS NULL OR body='')", selection)
        assertEquals(listOf(NUMBER), arguments)
    }

    @Test
    fun aNullColumnIsAnEmptyValue() {
        table.run("INSERT INTO sms (_id, date, type) VALUES (9, 5000, 5)")

        assertTrue(store.delete(ref(9), sms(address = "", body = "")).value())
        assertEquals(0L, table.number("SELECT count(*) FROM sms"))
    }

    @Test
    fun aRowThatStaysIsNotGone() {
        val id = store.insertFailed(sms())
        table.run("CREATE TRIGGER keep BEFORE DELETE ON sms BEGIN SELECT RAISE(IGNORE); END")

        assertFalse(store.delete(ref(id), sms()).value())
    }

    @Test
    fun aThrowIsSaidAsFailed() {
        val id = store.insertFailed(sms())
        table.throws = true

        assertTrue(store.find(sms()) === StoreAnswer.Failed)
        assertTrue(store.delete(ref(id), sms()) === StoreAnswer.Failed)
        assertTrue(store.outboxRows() === StoreAnswer.Failed)
        assertFalse(store.setBox(ref(id), sms(), MessageBox.SENT))
    }

    @Test
    fun accessLostDuringACallIsSaid() {
        val id = store.insertFailed(sms())
        table.beforeCall = { ready = false }

        assertTrue(store.delete(ref(id), sms()) === StoreAnswer.NoAccess)
    }

    @Test
    fun setBoxNeverTouchesAReceivedMessage() {
        table.run("INSERT INTO sms (_id, date, type) VALUES (9, 5000, 1)")

        assertFalse(store.setBox(ref(9), sms(address = "", body = ""), MessageBox.FAILED))
    }
}
