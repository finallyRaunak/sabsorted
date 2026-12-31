package com.itoolverse.sabsorted.messaging.fake

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.store.KeptRow
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.OpenRows
import com.itoolverse.sabsorted.data.store.PictureTables
import com.itoolverse.sabsorted.data.store.ReceiveTables
import com.itoolverse.sabsorted.data.store.Row
import com.itoolverse.sabsorted.data.store.RowSource

private val SCHEMA =
    listOf(
        "CREATE TABLE sms (_id INTEGER PRIMARY KEY, address TEXT, body TEXT, date INTEGER, " +
            "date_sent INTEGER DEFAULT 0, sub_id INTEGER DEFAULT -1, type INTEGER, read INTEGER DEFAULT 0, " +
            "seen INTEGER DEFAULT 0, creator TEXT)",
        "CREATE TABLE pdu (_id INTEGER PRIMARY KEY AUTOINCREMENT, date INTEGER, date_sent INTEGER DEFAULT 0, " +
            "sub_id INTEGER DEFAULT -1, msg_box INTEGER, m_type INTEGER, read INTEGER DEFAULT 0, " +
            "seen INTEGER DEFAULT 0, creator TEXT, tr_id TEXT, ct_l TEXT, resp_txt TEXT, retr_txt TEXT, " +
            "retr_txt_cs INTEGER, exp INTEGER, " +
            "m_size INTEGER, " +
            "sub TEXT, sub_cs INTEGER, v INTEGER, thread_id INTEGER, ct_t TEXT)",
        "CREATE TABLE part (_id INTEGER PRIMARY KEY, mid INTEGER, seq INTEGER, ct TEXT, cid TEXT, cl TEXT, " +
            "name TEXT, chset INTEGER, text TEXT, data BLOB)",
        "CREATE TABLE addr (_id INTEGER PRIMARY KEY, msg_id INTEGER, address TEXT, type INTEGER, charset INTEGER)",
    )

/**
 * The tables of Android's store in an SQLite in memory, so that the app's own selections are run. A new id is
 * the highest plus one, so a removed one comes back.
 */
class FakeReceiveTables {
    private val connection: SQLiteConnection = BundledSQLiteDriver().open(":memory:")

    /** The package written as `creator` of an insert. */
    var creator: String? = "com.itoolverse.sabsorted"

    /** The default SMS SIM, which Android writes for an insert that names none; -1 for none. */
    var defaultSubId = 1

    var refuses = false

    /** Asked before each call that the app makes: to fail it, as the provider may, by throwing. */
    var beforeCall: () -> Unit = {}

    init {
        SCHEMA.forEach(connection::execSQL)
    }

    /** A row of the SMS table, `type` 1 (inbox) unless given. Its id. */
    fun addSms(vararg values: Pair<String, Any?>): Long = add("sms", mapOf("type" to 1) + values)

    /** A picture message in the inbox, `date` in seconds, with its sender when [from] is given. Its id. */
    fun addMms(
        vararg values: Pair<String, Any?>,
        from: String? = null,
    ): Long {
        val id = add("pdu", mapOf("msg_box" to 1, "m_type" to 132) + values)
        if (from != null) add("addr", mapOf("msg_id" to id, "address" to from, "type" to 137))
        return id
    }

    fun remove(
        kind: MessageKind,
        id: Long,
    ) = connection.execSQL("DELETE FROM ${tableOf(kind)} WHERE _id=$id")

    fun markRead(
        kind: MessageKind,
        id: Long,
    ) = connection.execSQL("UPDATE ${tableOf(kind)} SET read=1 WHERE _id=$id")

    /** The value of one column, as a number. */
    fun number(
        kind: MessageKind,
        id: Long,
        column: String,
    ): Long? = query("SELECT $column FROM ${tableOf(kind)} WHERE _id=$id").single().number(column)

    /** Android takes no address of a picture message. */
    var refusesAddresses = false

    /** How many rows of picture messages were handed to the picture store. */
    var pictureRowsGiven = 0

    /** The query of a picture message's rows fails. */
    var failsPictureQueries = false

    /** The query of the SMS table fails. */
    var failsSmsQueries = false

    private val threads = mutableListOf<String>()

    /** The values of one column of a picture message, as text. */
    fun pictureText(
        id: Long,
        column: String,
    ): String? = query("SELECT $column FROM pdu WHERE _id=$id").single().text(column)

    fun count(table: String): Long = query("SELECT COUNT(*) AS n FROM $table").single().number("n")!!

    /** The address rows of a picture message, as "type address charset". */
    fun addressesOf(id: Long): List<String> =
        query("SELECT type, address, charset FROM addr WHERE msg_id=$id ORDER BY _id").map {
            "${it.number("type")} ${it.text("address")} ${it.number("charset")}"
        }

    fun thread(address: String): Long {
        if (address !in threads) threads.add(address)
        return threads.indexOf(address) + 1L
    }

    internal val pictureTables: PictureTables =
        object : PictureTables {
            override fun messages(): RowSource {
                val all = source("pdu", null)
                return RowSource { columns, selection, order ->
                    beforeCall()
                    check(!failsPictureQueries) { "made-up failure" }
                    all.open(columns, selection, order).also { pictureRowsGiven += it.count }
                }
            }

            override fun addresses(mmsId: Long) = source("addr", "msg_id=$mmsId")

            override fun insertNotice(values: Map<String, Any>): Long {
                beforeCall()
                return if (refuses) 0 else add("pdu", values + ("creator" to creator))
            }

            override fun insertAddress(
                mmsId: Long,
                values: Map<String, Any>,
            ): Long = if (refuses || refusesAddresses) 0 else add("addr", values + ("msg_id" to mmsId))

            override fun threadOf(address: String): Long = thread(address)

            override fun addressOfThread(threadId: Long): String? = threads.getOrNull(threadId.toInt() - 1)
        }

    internal val tables: ReceiveTables =
        object : ReceiveTables {
            override fun messages(kind: MessageKind): RowSource {
                val all = source(tableOf(kind), null)
                return RowSource { columns, selection, order ->
                    beforeCall()
                    check(!failsSmsQueries || kind != MessageKind.SMS) { "made-up failure" }
                    all.open(columns, selection, order)
                }
            }

            override fun addresses(mmsId: Long) = source("addr", "msg_id=$mmsId")

            override fun setSeen(
                kind: MessageKind,
                seen: Boolean,
                selection: String,
            ): Int {
                beforeCall()
                if (refuses) return 0
                connection.execSQL("UPDATE ${tableOf(kind)} SET seen=${if (seen) 1 else 0} WHERE $selection")
                return query("SELECT changes() AS n").single().number("n")!!.toInt()
            }

            override fun insert(sms: NewSms): Long {
                beforeCall()
                if (refuses) return 0
                val values =
                    mutableMapOf<String, Any?>(
                        "address" to sms.sender,
                        "body" to sms.body,
                        "date" to sms.arrivedAtMs,
                        "type" to 1,
                        "creator" to creator,
                    )
                sms.sentAtMs?.let { values["date_sent"] = it }
                (sms.subId ?: defaultSubId.takeIf { it >= 0 })?.let { values["sub_id"] = it }
                return add("sms", values)
            }
        }

    private fun tableOf(kind: MessageKind) = if (kind == MessageKind.SMS) "sms" else "pdu"

    internal fun add(
        table: String,
        values: Map<String, Any?>,
    ): Long {
        val columns = values.keys.joinToString()
        val marks = values.keys.joinToString { "?" }
        connection.prepare("INSERT INTO $table ($columns) VALUES ($marks)").use { statement ->
            values.values.forEachIndexed { index, value -> statement.bind(index + 1, value) }
            statement.step()
        }
        return query("SELECT last_insert_rowid() AS n").single().number("n")!!
    }

    private fun SQLiteStatement.bind(
        index: Int,
        value: Any?,
    ) = when (value) {
        null -> bindNull(index)
        is ByteArray -> bindBlob(index, value)
        is Number -> bindLong(index, value.toLong())
        else -> bindText(index, value.toString())
    }

    internal fun source(
        table: String,
        always: String?,
    ) = RowSource { columns, selection, order ->
        val where = listOfNotNull(always, selection).joinToString(" AND ") { "($it)" }
        val sql =
            "SELECT ${columns.joinToString()} FROM $table" +
                (if (where.isEmpty()) "" else " WHERE $where") +
                (order?.let { " ORDER BY $it" } ?: "")
        Listed(query(sql))
    }

    /** A statement that changes rows, with the arguments of its marks. How many rows changed. */
    internal fun change(
        sql: String,
        arguments: List<Any?> = emptyList(),
    ): Int {
        connection.prepare(sql).use { statement ->
            arguments.forEachIndexed { index, value -> statement.bind(index + 1, value) }
            statement.step()
        }
        return query("SELECT changes() AS n").single().number("n")!!.toInt()
    }

    internal fun bytes(sql: String): ByteArray? =
        connection.prepare(sql).use { if (it.step() && !it.isNull(0)) it.getBlob(0) else null }

    internal fun query(
        sql: String,
        arguments: List<Any?> = emptyList(),
    ): List<Row> =
        connection.prepare(sql).use { statement ->
            arguments.forEachIndexed { index, value -> statement.bind(index + 1, value) }
            buildList {
                while (statement.step()) {
                    val values =
                        (0 until statement.getColumnCount()).associate { index ->
                            val isNull = statement.isNull(index)
                            val text = if (isNull) null else statement.getText(index)
                            statement.getColumnName(index) to (text to text?.toLongOrNull())
                        }
                    add(KeptRow(values))
                }
            }
        }
}

private class Listed(
    private val rows: List<Row>,
) : OpenRows {
    private var at = -1
    override val count get() = rows.size
    override val row get() = rows[at]

    override fun next() = ++at < rows.size

    override fun close() = Unit
}
