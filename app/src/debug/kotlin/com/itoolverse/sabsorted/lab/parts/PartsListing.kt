// What `msg-list` tells: ids, states and times, and of a made-up text its number.

package com.itoolverse.sabsorted.lab.parts

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.messaging.receive.HeldFile
import java.io.File

/** A made-up message's own number, which is all that is told of its text. */
private val NUMBERED = Regex("""\bmsg (\d{6})\b""")

private const val SEND_COLUMNS = "id, state, attempt, part_count, provider_id, kind, message_date_ms, handed_at"
private val SEND_NAMES = arrayOf("id", "state", "attempt", "partCount", "provider", "kind", "date", "handedAt")

private fun <T> SQLiteConnection.rows(
    query: String,
    row: SQLiteStatement.() -> T,
): List<T> = prepare(query).use { statement -> generateSequence { statement.takeIf { it.step() }?.row() }.toList() }

/** The row's values, and `msg`, the number in the text of the column [body]. */
private fun SQLiteStatement.numbered(
    body: Int,
    vararg names: String,
): Map<String, Any?> = values(*names) + ("msg" to numberIn(if (isNull(body)) "" else getText(body)))

private fun numberIn(text: String): Long? {
    val found = NUMBERED.find(text) ?: return null
    return found.groupValues[1].toLong()
}

private fun SQLiteStatement.values(vararg names: String): Map<String, Any?> =
    names.withIndex().associate { (index, name) ->
        name to
            when {
                isNull(index) -> null

                // Only columns of numbers and of fixed words are asked for.
                else -> getText(index).let { it.toLongOrNull() ?: it }
            }
    }

/** Ids, states and times of [held] and of the work in [user], which is opened to read. */
@Suppress("SpreadOperator") // A few names, for a handful of rows.
internal fun listing(
    held: List<HeldFile>,
    user: File,
): Map<String, Any?> {
    val files =
        held.map {
            mapOf("id" to it.id, "at" to it.message.arrivedAtMs, "tried" to it.isTried, "alerted" to it.isAlerted)
        }
    val work =
        runCatching {
            val connection = BundledSQLiteDriver().open(user.path, SQLITE_OPEN_READONLY)
            try {
                connection.execSQL("PRAGMA busy_timeout = 2000")
                mapOf(
                    "sends" to
                        connection.rows("SELECT $SEND_COLUMNS, body FROM send ORDER BY message_date_ms") {
                            numbered(SEND_NAMES.size, *SEND_NAMES)
                        },
                    "drafts" to connection.rows("SELECT updated_at, body FROM draft") { numbered(1, "at") },
                    "parts" to
                        connection.rows(
                            "SELECT send_id, attempt, part_index, sent_result, delivery_result FROM send_part " +
                                "ORDER BY send_id, attempt, part_index",
                        ) { values("send", "attempt", "index", "sent", "delivery") },
                    "downloads" to
                        connection.rows(
                            "SELECT operation_id, provider_id, state, new_provider_id, ack_state FROM mms_download",
                        ) { values("id", "provider", "state", "new", "ack") },
                )
            } finally {
                connection.close()
            }
        }.getOrElse { mapOf("unreadable" to 1) }
    return mapOf("held" to files) + work
}
