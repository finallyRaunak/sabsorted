package com.itoolverse.sabsorted.messaging.send

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.store.SmsTable
import com.itoolverse.sabsorted.data.store.StoreDraft

/** The columns of Android's SMS table that sending touches, in a real SQLite, so that each selection is run. */
internal class SqliteSmsTable : SmsTable {
    val connection: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
    val deletions = mutableListOf<Pair<String, List<String>>>()
    var answersInsertWith: String? = null
    var throws = false
    var throwsAfterInsert = false
    var beforeCall: () -> Unit = {}

    init {
        connection.execSQL(
            "CREATE TABLE sms (_id INTEGER PRIMARY KEY, address TEXT, body TEXT, date INTEGER, " +
                "type INTEGER, read INTEGER, seen INTEGER, sub_id INTEGER DEFAULT -1, thread_id INTEGER)",
        )
    }

    override fun insert(values: Map<String, Any>): String? {
        called()
        answersInsertWith?.let { return it }
        val columns = values.keys.toList()
        val marks = columns.joinToString { "?" }
        run("INSERT INTO sms (${columns.joinToString()}) VALUES ($marks)", columns.map { values.getValue(it) })
        check(!throwsAfterInsert) { "made up failure" }
        return number("SELECT last_insert_rowid()").toString()
    }

    override fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int {
        called()
        val columns = values.keys.toList()
        val sets = columns.joinToString { "$it=?" }
        run("UPDATE sms SET $sets WHERE $selection", columns.map { values.getValue(it) } + arguments)
        return number("SELECT changes()").toInt()
    }

    override fun delete(
        selection: String,
        arguments: List<String>,
    ): Int {
        called()
        deletions += selection to arguments
        run("DELETE FROM sms WHERE $selection", arguments)
        return number("SELECT changes()").toInt()
    }

    override fun stamps(
        selection: String,
        arguments: List<String>,
    ): List<Pair<Long, Long>> {
        called()
        return prepared("SELECT _id, date FROM sms WHERE $selection ORDER BY _id", arguments) { statement ->
            buildList { while (statement.step()) add(statement.getLong(0) to statement.getLong(1)) }
        }
    }

    override fun drafts(): List<StoreDraft> {
        called()
        val columns = "_id, thread_id, address, body, date, sub_id"
        val sql = "SELECT $columns FROM sms WHERE type=3 ORDER BY date DESC, _id DESC"
        return prepared(sql, emptyList()) { row ->
            buildList {
                while (row.step()) {
                    add(
                        StoreDraft(
                            id = row.getLong(0),
                            threadId = if (row.isNull(1)) null else row.getLong(1),
                            address = if (row.isNull(2)) "" else row.getText(2),
                            body = if (row.isNull(3)) "" else row.getText(3),
                            dateMs = row.getLong(4),
                            subId = row.getInt(5).takeIf { it >= 0 },
                        ),
                    )
                }
            }
        }
    }

    fun run(
        sql: String,
        values: List<Any> = emptyList(),
    ) = prepared(sql, values) { it.step() }

    fun number(sql: String): Long =
        prepared(sql, emptyList()) {
            it.step()
            it.getLong(0)
        }

    fun text(sql: String): String? =
        prepared(sql, emptyList()) { if (it.step() && !it.isNull(0)) it.getText(0) else null }

    private fun called() {
        beforeCall()
        check(!throws) { "made up failure" }
    }

    private fun <T> prepared(
        sql: String,
        values: List<Any>,
        read: (SQLiteStatement) -> T,
    ): T {
        val statement = connection.prepare(sql)
        return try {
            values.forEachIndexed { index, value ->
                if (value is Number) {
                    statement.bindLong(index + 1, value.toLong())
                } else {
                    statement.bindText(index + 1, value.toString())
                }
            }
            read(statement)
        } finally {
            statement.close()
        }
    }
}
