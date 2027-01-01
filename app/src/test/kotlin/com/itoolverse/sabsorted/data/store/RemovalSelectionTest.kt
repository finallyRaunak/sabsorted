package com.itoolverse.sabsorted.data.store

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private const val DATE = 1_767_225_600_000L

/** The condition of a delete, run on a real SQLite: it takes the one row it names and no other. */
class RemovalSelectionTest {
    private val database: SQLiteConnection =
        BundledSQLiteDriver().open(":memory:").apply {
            execSQL("CREATE TABLE sms (_id INTEGER PRIMARY KEY, address TEXT, body TEXT, date INTEGER)")
            execSQL(
                "CREATE TABLE pdu (_id INTEGER PRIMARY KEY, date INTEGER, msg_box INTEGER, m_type INTEGER, " +
                    "tr_id TEXT, m_id TEXT, ct_l TEXT)",
            )
        }

    @After
    fun close() = database.close()

    private fun row(
        id: Long,
        address: String?,
        body: String?,
        date: Long = DATE,
    ) = database.prepare("INSERT INTO sms VALUES (?,?,?,?)").use {
        it.bindLong(1, id)
        if (address == null) it.bindNull(2) else it.bindText(2, address)
        if (body == null) it.bindNull(3) else it.bindText(3, body)
        it.bindLong(4, date)
        it.step()
    }

    private fun delete(
        table: String,
        message: StoredMessage,
        guard: RowGuard = RowGuard(),
    ): Int {
        val (selection, arguments) = removalSelection(message, guard)
        database.prepare("DELETE FROM $table WHERE $selection").use {
            arguments.forEachIndexed { index, argument -> it.bindText(index + 1, argument) }
            it.step()
        }
        return database.prepare("SELECT changes()").use {
            it.step()
            it.getLong(0).toInt()
        }
    }

    private fun ids(table: String): List<Long> =
        database.prepare("SELECT _id FROM $table ORDER BY _id").use {
            buildList { while (it.step()) add(it.getLong(0)) }
        }

    @Test
    fun `only the row that was read is taken, and its twin stays`() {
        row(1, phoneSender(1), "Made-up line.")
        row(2, phoneSender(1), "Made-up line.")

        assertEquals(1, delete("sms", storedSms(id = 1, body = "Made-up line.", dateMs = DATE)))

        assertEquals(listOf(2L), ids("sms"))
    }

    @Test
    fun `a row that changed or was replaced is not taken`() {
        val read = storedSms(id = 1, body = "Made-up line.", dateMs = DATE)
        val others =
            listOf(
                Triple(phoneSender(1), "Another line.", DATE),
                Triple(phoneSender(2), "Made-up line.", DATE),
                Triple(phoneSender(1), "Made-up line.", DATE + 1),
                Triple(phoneSender(1), "made-up line.", DATE),
            )
        others.forEach { (address, body, date) ->
            database.execSQL("DELETE FROM sms")
            row(1, address, body, date)

            assertEquals(0, delete("sms", read))
        }
    }

    @Test
    fun `an empty sender and text match an empty or missing value only`() {
        val read = storedSms(id = 1, address = null, body = "", dateMs = DATE)
        row(1, null, "")

        assertEquals(1, delete("sms", read))

        row(1, phoneSender(1), null)
        assertEquals(0, delete("sms", read))
    }

    @Test
    fun `a picture message is named by its date, box, transaction and message id`() {
        val read = storedMms(id = 7, dateMs = DATE)
        val guard = RowGuard(mapOf("msg_box" to "1", "m_type" to "132", "tr_id" to "made-up-tr"))

        fun put(
            transaction: String,
            messageId: String?,
        ) = database.execSQL(
            "INSERT OR REPLACE INTO pdu VALUES (7, ${DATE / 1000}, 1, 132, '$transaction', " +
                "${messageId?.let { "'$it'" } ?: "NULL"}, NULL)",
        )
        put("other-tr", null)
        assertEquals(0, delete("pdu", read, guard))
        put("made-up-tr", "made-up-id")
        assertEquals(0, delete("pdu", read, guard))
        put("made-up-tr", null)
        assertEquals(1, delete("pdu", read, guard))
    }

    @Test
    fun `a sent message is named the same way`() {
        row(1, phoneSender(1), "Made-up line.")

        assertEquals(1, delete("sms", storedSms(id = 1, body = "Made-up line.", box = MessageBox.SENT)))
    }

    @Test
    fun `a picture message's row has to hold all that was read of it`() {
        // Named here again, so that a column left out of the list is noticed.
        val columns = listOf("msg_box", "m_type", "tr_id", "m_id", "ct_l")
        val guard = RowGuard(GUARD_COLUMNS.associateWith { "1" })
        columns.forEach { changed ->
            val values = columns.joinToString { if (it == changed) "'2'" else "'1'" }
            database.execSQL(
                "INSERT OR REPLACE INTO pdu (_id, date, ${columns.joinToString()}) " +
                    "VALUES (7, ${DATE / 1000}, $values)",
            )

            assertEquals(changed, 0, delete("pdu", storedMms(id = 7, dateMs = DATE), guard))
        }
    }
}
