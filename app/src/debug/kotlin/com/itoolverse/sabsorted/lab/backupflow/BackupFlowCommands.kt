// The Lab's `bkp-*` commands, for `scripts/lab/backupflow.py`. Each returns at once and works on a thread of its
// own. Its answer is the file `files/lab/backupflow/<command>.json`, written whole when it is done.

package com.itoolverse.sabsorted.lab.backupflow

import android.content.ContentValues
import android.content.Context
import android.os.Bundle
import android.provider.Telephony
import com.itoolverse.sabsorted.backup.PhoneExportContent
import com.itoolverse.sabsorted.backup.restore.BackupFinder
import com.itoolverse.sabsorted.backup.restore.Restores
import com.itoolverse.sabsorted.backup.run.AndroidBackupPlaces
import com.itoolverse.sabsorted.backup.run.BackupRunner
import com.itoolverse.sabsorted.backup.run.Backups
import com.itoolverse.sabsorted.backup.run.RunReason
import com.itoolverse.sabsorted.backup.xml.ExportEnd
import com.itoolverse.sabsorted.backup.xml.XmlExporter
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.data.DataEntryPoint
import com.itoolverse.sabsorted.lab.data.Filled
import com.itoolverse.sabsorted.lab.data.PictureInserter
import com.itoolverse.sabsorted.lab.data.json
import com.itoolverse.sabsorted.lab.data.writeAtOnce
import com.itoolverse.sabsorted.lab.insertRow
import com.itoolverse.sabsorted.lab.labDirectory
import com.itoolverse.sabsorted.lab.parts.partsDirectory
import com.itoolverse.sabsorted.removal.Removal
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.ZoneId
import kotlin.concurrent.thread

private const val READ_BYTES = 64 * 1024

/** The app's own instances, so that a command acts on the same objects as the app. */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface BackupFlowEntryPoint {
    fun backups(): Backups

    fun runner(): BackupRunner

    fun databases(): DatabaseAccess

    fun exportContent(): PhoneExportContent

    fun phoneState(): PhoneStateRepository

    fun finder(): BackupFinder

    fun restores(): Restores

    fun removal(): Removal
}

internal fun folderOf(context: Context) = File(labDirectory(context), "backupflow").apply { mkdirs() }

internal class Call(
    val context: Context,
    val args: Bundle,
) {
    val entry = EntryPointAccessors.fromApplication(context.applicationContext, BackupFlowEntryPoint::class.java)
    val data = EntryPointAccessors.fromApplication(context.applicationContext, DataEntryPoint::class.java)
}

private fun command(
    name: String,
    work: suspend Call.() -> Map<String, Any?>,
) = object : LabCommand {
    override val name = name

    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) {
        val call = Call(context, Bundle(args))
        val answer = File(folderOf(context), "$name.json").apply { delete() }
        thread {
            // The class alone of what was thrown: its message could quote content.
            val result =
                runCatching { runBlocking { call.work() } }
                    .getOrElse { mapOf("failed" to 1, "thrown" to it.javaClass.simpleName) }
            val calls = callsIn(File(partsDirectory(context), "calls"))
            writeAtOnce(answer, json(result + ("calls" to calls)))
        }
    }
}

internal suspend fun Call.records() = entry.databases().user { it.backups().all() }

private suspend fun Call.backUp(): Map<String, Any?> {
    val backups = entry.backups()
    val isSet =
        backups.turnOn() &&
            if (args.getBoolean("protect")) {
                backups.setPassphrase(LAB_PASSPHRASE.toCharArray(), args.getString("hint"))
            } else {
                backups.removePassphrase()
            }
    val end = if (isSet) entry.runner().run(RunReason.ASKED) else null
    return backupAnswer(end, records())
}

private suspend fun Call.export(): Map<String, Any?> {
    val file = File(folderOf(context), "export.xml")
    val content = entry.exportContent()
    val exporter = XmlExporter(content, System::currentTimeMillis, ZoneId.systemDefault())
    val end = file.outputStream().use { exporter.write(it) }
    val without = mapOf("unreadable" to content.without.unreadable, "notDownloaded" to content.without.notDownloaded)
    return without +
        when (end) {
            is ExportEnd.Done -> {
                mapOf("end" to "DONE", "messages" to end.messages, "leftOutParts" to end.leftOutParts)
            }

            is ExportEnd.Failed -> {
                file.delete()
                mapOf("end" to "FAILED", "problem" to end.problem.name)
            }
        }
}

private suspend fun Call.state(): Map<String, Any?> {
    // Its own look at the folder: the app's part would count this as a call.
    val places =
        AndroidBackupPlaces(context) {
            runBlocking {
                entry
                    .phoneState()
                    .state
                    .first()
                    .backupFolder
            }
        }
    val files = places.find().files.map { it.uri to sizeOf(places, it.uri) }
    val databases = entry.databases()
    val status = entry.backups().status.first()
    // Of the restore of this process, which may have gone on by itself after a start.
    val restored = entry.restores().progress.first()
    val counts =
        mapOf(
            "restoreEnd" to restored.state?.name,
            "restoreProblem" to restored.problem?.name,
            "added" to restored.added,
            "alreadyHere" to restored.alreadyHere,
            "refused" to restored.refused,
            "skipped" to restored.skipped,
            "on" to status.isOn,
            "key" to status.key.name,
            "problem" to (status.problem?.name ?: "NONE"),
            "leftOutParts" to status.leftOutParts,
            "notDownloaded" to status.notDownloaded,
            "notSaved" to status.notSaved,
            "unreadable" to status.unreadable,
            "state" to status.state.name,
            "lastGood" to (status.lastGoodAt != null),
            "overdue" to (status.overdueSince != null),
        )
    return counts +
        stateAnswer(
            records = records(),
            operation = databases.user { it.backups().operation() },
            isRestoreRunning = databases.user { it.backups().isRestoreRunning() } == true,
            files = files,
            isRemoving = databases.user { it.removals().unfinished().isNotEmpty() } == true,
        )
}

private fun sizeOf(
    places: AndroidBackupPlaces,
    uri: String,
): Long? =
    runCatching {
        places.open(uri)?.use { input ->
            val buffer = ByteArray(READ_BYTES)
            generateSequence { input.read(buffer).takeIf { it >= 0 } }.sumOf { it.toLong() }
        }
    }.getOrNull()

private fun Call.insert(message: Filled): Boolean {
    val type = if (message.incoming) Telephony.Sms.MESSAGE_TYPE_INBOX else Telephony.Sms.MESSAGE_TYPE_SENT
    val row =
        ContentValues().apply {
            put(Telephony.Sms.ADDRESS, message.address)
            put(Telephony.Sms.BODY, message.body)
            put(Telephony.Sms.DATE, message.dateMs)
            put(Telephony.Sms.TYPE, type)
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
    return insertRow { context.contentResolver.insert(Telephony.Sms.CONTENT_URI, row) } > 0
}

/** `bkp-seed` with `sms`, `mms` and `start`, the first number. Only the SMS app's writes are taken. */
private fun Call.seed(): Map<String, Any?> {
    val plan = seedPlan(args.getInt("sms"), args.getInt("mms"), args.getInt("start"), System.currentTimeMillis())
    val pictures = PictureInserter(context, args.getInt("bytes"))
    val (mms, sms) = plan.partition { it.isPicture }
    return mapOf("sms" to sms.count { insert(it) }, "mms" to mms.count { pictures.insert(it) != null })
}

internal val backupFlowCommands: List<LabCommand> =
    listOf(
        command("bkp-about") { aboutAnswer() },
        command("bkp-backup") { backUp() },
        command("bkp-xml-export") { export() },
        command("bkp-state") { state() },
        command("bkp-seed") { seed() },
        command("bkp-restore") { restore() },
        command("bkp-remove") { remove() },
        command("bkp-ids") { ids() },
        command("bkp-read") { readWhole() },
        command("bkp-release") { release() },
        command("bkp-decide") { decide() },
        command("bkp-decisions") { decisions() },
        command("bkp-empty") { emptyBin() },
        command("bkp-now") { backUpNow() },
        command("bkp-off") { switchOff() },
        command("bkp-pass") { passphraseOnly() },
        command("bkp-find") { offered() },
    )
