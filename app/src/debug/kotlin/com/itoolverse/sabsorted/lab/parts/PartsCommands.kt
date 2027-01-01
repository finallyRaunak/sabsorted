// `msg-db` and `msg-list`: what a script does to the databases and asks of what the app has not finished.

package com.itoolverse.sabsorted.lab.parts

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.work.WorkManager
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.data.json
import com.itoolverse.sabsorted.lab.data.writeAtOnce
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import com.itoolverse.sabsorted.messaging.send.RESULT_WAIT_WORK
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
    // Whether the job that ends a wait for send results is there: a `SENDING` send is only right with it.
    val wait = WorkManager.getInstance(context).getWorkInfosForUniqueWork(RESULT_WAIT_WORK).get()
    val answer = listing(held.list(), context.getDatabasePath("user.db"))
    writeAtOnce(partsAnswer(context, "list"), json(answer + ("resultWait" to wait.map { it.state.name })))
}

internal val partsCommands: List<LabCommand> =
    listOf(
        command("msg-db", ::database),
        command("msg-list") { context, _ -> list(context) },
    )
