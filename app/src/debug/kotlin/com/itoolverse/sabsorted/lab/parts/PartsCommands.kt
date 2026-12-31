// `msg-db` and `msg-list`: what a script does to the databases and asks of what the app has not finished.

package com.itoolverse.sabsorted.lab.parts

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.data.json
import com.itoolverse.sabsorted.lab.data.writeAtOnce
import com.itoolverse.sabsorted.messaging.receive.HeldFile
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import java.io.File
import kotlin.concurrent.thread

private val DATABASES = mapOf("user" to listOf("user.db"), "derived" to listOf("derived.db"))
private val BESIDE = listOf("", "-wal", "-shm", "-journal")
private const val DEFAULT_SECONDS = 10
private const val SECOND_MS = 1_000L

/**
 * Takes each of [files] for one writer, runs [meanwhile] and lets them go. The app's own SQLite is used: two
 * libraries in one process would not see each other's locks. A journal by rollback refuses readers too; a
 * write-ahead log refuses writers alone.
 */
internal fun holdLocked(
    files: List<File>,
    onHeld: () -> Unit,
    meanwhile: () -> Unit,
) {
    val connections = mutableListOf<SQLiteConnection>()
    try {
        files.forEach { file ->
            val connection = BundledSQLiteDriver().open(file.path)
            connections += connection
            connection.execSQL("PRAGMA busy_timeout = 5000")
            connection.execSQL("BEGIN EXCLUSIVE")
        }
        onHeld()
        meanwhile()
    } finally {
        connections.forEach { it.close() }
    }
}

/** Takes away, or gives back, the owner's right to read and write. What is open already stays open. */
internal fun setReadable(
    databases: List<File>,
    isReadable: Boolean,
) {
    databases
        .flatMap { database -> BESIDE.map { File(database.path + it) } }
        .filter { it.exists() }
        .forEach {
            it.setReadable(isReadable, true)
            it.setWritable(isReadable, true)
        }
}

private fun <T> SQLiteConnection.rows(
    query: String,
    row: SQLiteStatement.() -> T,
): List<T> = prepare(query).use { statement -> generateSequence { statement.takeIf { it.step() }?.row() }.toList() }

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
                        connection.rows(
                            "SELECT id, state, attempt, part_count, provider_id, kind, message_date_ms, handed_at " +
                                "FROM send ORDER BY message_date_ms",
                        ) { values("id", "state", "attempt", "partCount", "provider", "kind", "date", "handedAt") },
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

private fun databasesOf(
    context: Context,
    which: String?,
): List<File> =
    (if (which == "both") DATABASES.values.flatten() else DATABASES.getValue(which.orEmpty()))
        .map { context.getDatabasePath(it) }
        .filter { it.exists() }
        .also { check(it.isNotEmpty()) { "no database" } }

private fun command(
    name: String,
    work: (Context, Bundle) -> Unit,
) = object : LabCommand {
    override val name = name

    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) = work(context, args)
}

internal fun partsAnswer(
    context: Context,
    name: String,
): File = File(partsDirectory(context).apply { mkdirs() }, "$name.json")

/**
 * `msg-db` with `db` (user, derived, both) and `do`: `hold` for `seconds`, `unreadable`, `readable`. A hold
 * goes on after the command: `hold.json` says `held` and then `released`.
 */
private fun database(
    context: Context,
    args: Bundle,
) {
    val files = databasesOf(context, args.getString("db"))
    when (val act = args.getString("do")) {
        "hold" -> {
            val answer = partsAnswer(context, "hold").apply { delete() }
            val millis = args.getInt("seconds", DEFAULT_SECONDS) * SECOND_MS
            thread {
                holdLocked(files, onHeld = { writeAtOnce(answer, json(mapOf("state" to "held"))) }) {
                    SystemClock.sleep(millis)
                }
                writeAtOnce(answer, json(mapOf("state" to "released")))
            }
        }

        "unreadable", "readable" -> {
            setReadable(files, act == "readable")
        }

        else -> {
            error("no such act")
        }
    }
}

private fun list(context: Context) {
    // Its own reader of the files: the app's parts would count this as their call.
    val held =
        StoredHeldFiles(
            File(context.filesDir, "incoming_hold"),
            ReserveFile(File(context.filesDir, "reserve")),
            0,
        )
    writeAtOnce(partsAnswer(context, "list"), json(listing(held.list(), context.getDatabasePath("user.db"))))
}

internal val partsCommands: List<LabCommand> =
    listOf(
        command("msg-db", ::database),
        command("msg-list") { context, _ -> list(context) },
    )
