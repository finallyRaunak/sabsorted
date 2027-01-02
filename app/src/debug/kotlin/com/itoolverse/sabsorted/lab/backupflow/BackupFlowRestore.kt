// `bkp-restore`: a restore or an XML import, begun as a screen would and waited for.

package com.itoolverse.sabsorted.lab.backupflow

import android.net.Uri
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.restore.FileToRestore
import com.itoolverse.sabsorted.backup.restore.Looked
import com.itoolverse.sabsorted.backup.restore.RestoreProblem
import com.itoolverse.sabsorted.backup.restore.RestoreProgress
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.RestoreSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private const val DEFAULT_WAIT_SECONDS = 80
private const val NOT_ASKED = -1
private const val MILLIS_IN_SECOND = 1_000L

/**
 * `bkp-restore` with `xml`, `messagesOnly` and `seq`, the backup to take (else the newest good one). Begins it as a
 * screen would, and waits `wait` seconds while its worker runs it. `file` takes one put into the Lab's folder
 * instead, `protect` says it has the passphrase, `wrong` gives another one, and `lookOnly` begins nothing.
 */
internal suspend fun Call.restore(): Map<String, Any?> {
    val (file, isProtected) = chosenFile() ?: return restoreAnswer(null, null)
    val passphrase = if (args.getBoolean("wrong")) "$LAB_PASSPHRASE not" else LAB_PASSPHRASE
    val unlock = if (isProtected) Unlock.Passphrase(passphrase.toCharArray()) else Unlock.None
    val restores = entry.restores()
    val looked =
        try {
            restores.look(file, unlock)
        } finally {
            (unlock as? Unlock.Passphrase)?.clear()
        }
    val ended = if (args.getBoolean("lookOnly")) null else run(looked)
    return restoreAnswer(looked, ended)
}

private suspend fun Call.run(looked: Looked): RestoreProgress? {
    val restores = entry.restores()
    // What was told before this one, by which its own end is known apart.
    val before = restores.progress.first()
    val messagesOnly = args.getBoolean("messagesOnly")
    if (!restores.begin(looked, withSettings = !messagesOnly, messagesOnly = messagesOnly)) return null
    val waitMs = args.getInt("wait", DEFAULT_WAIT_SECONDS) * MILLIS_IN_SECOND
    return withTimeoutOrNull(waitMs) { restores.progress.first { it !== before && isOver(it) } }
        ?: restores.progress.first()
}

// A restore that this one replaced is told as ended, and is not this one's end.
private fun isOver(progress: RestoreProgress) =
    when (progress.state) {
        OperationState.DONE, OperationState.PAUSED -> true
        OperationState.FAILED -> progress.problem != RestoreProblem.ENDED
        else -> false
    }

/** The file to restore and whether it is protected. Null when there is no such backup. */
@Suppress("ReturnCount") // One for each kind of file.
private suspend fun Call.chosenFile(): Pair<FileToRestore, Boolean>? {
    if (args.getBoolean("xml")) {
        val uri = Uri.fromFile(File(folderOf(context), "export.xml")).toString()
        return FileToRestore(RestoreSource.XML, uri) to false
    }
    // The one the app finds by itself: 0 the newest, 1 the one before it.
    val found = args.getInt("found", NOT_ASKED)
    if (found != NOT_ASKED) {
        val finder = entry.finder()
        val newest = finder.find().newestFirst.firstOrNull() ?: return null
        val taken = if (found == 0) newest else finder.olderThan(newest.file) ?: return null
        return taken.file to args.getBoolean("protect")
    }
    val name = args.getString("file")
    if (name != null) {
        val uri = Uri.fromFile(File(folderOf(context), name)).toString()
        return FileToRestore(RestoreSource.BACKUP, uri) to args.getBoolean("protect")
    }
    val seq = args.getInt("seq")
    val good = records().orEmpty().filter { it.verifiedAt != null }
    val record = if (seq > 0) good.firstOrNull { it.seq == seq.toLong() } else good.lastOrNull()
    return record?.uri?.let { FileToRestore(RestoreSource.BACKUP, it) to record.isProtected }
}
