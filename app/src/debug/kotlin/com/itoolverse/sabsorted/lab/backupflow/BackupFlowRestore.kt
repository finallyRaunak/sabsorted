// `bkp-restore`: a restore or an XML import, begun as a screen would and waited for.

package com.itoolverse.sabsorted.lab.backupflow

import android.net.Uri
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.restore.FileToRestore
import com.itoolverse.sabsorted.backup.restore.RestoreProblem
import com.itoolverse.sabsorted.backup.restore.RestoreProgress
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.RestoreSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private const val RESTORE_WAIT_MS = 80_000L

/**
 * `bkp-restore` with `xml`, `messagesOnly` and `seq`, the backup to take (else the newest good one). Begins it as a
 * screen would, and waits while its worker runs it.
 */
internal suspend fun Call.restore(): Map<String, Any?> {
    val (file, isProtected) = chosenFile() ?: return restoreAnswer(null, null)
    val unlock = if (isProtected) Unlock.Passphrase(LAB_PASSPHRASE.toCharArray()) else Unlock.None
    val restores = entry.restores()
    val looked =
        try {
            restores.look(file, unlock)
        } finally {
            (unlock as? Unlock.Passphrase)?.clear()
        }
    // What was told before this one, by which its own end is known apart.
    val before = restores.progress.first()
    val messagesOnly = args.getBoolean("messagesOnly")
    val isBegun = restores.begin(looked, withSettings = !messagesOnly, messagesOnly = messagesOnly)
    val ended =
        if (isBegun) {
            withTimeoutOrNull(RESTORE_WAIT_MS) { restores.progress.first { it !== before && isOver(it) } }
                ?: restores.progress.first()
        } else {
            null
        }
    return restoreAnswer(looked, ended)
}

// A restore that this one replaced is told as ended, and is not this one's end.
private fun isOver(progress: RestoreProgress) =
    when (progress.state) {
        OperationState.DONE, OperationState.PAUSED -> true
        OperationState.FAILED -> progress.problem != RestoreProblem.ENDED
        else -> false
    }

/** The file to restore and whether it is protected. Null when there is no such backup. */
private suspend fun Call.chosenFile(): Pair<FileToRestore, Boolean>? {
    if (args.getBoolean("xml")) {
        val uri = Uri.fromFile(File(folderOf(context), "export.xml")).toString()
        return FileToRestore(RestoreSource.XML, uri) to false
    }
    val seq = args.getInt("seq")
    val good = records().orEmpty().filter { it.verifiedAt != null }
    val record = if (seq > 0) good.firstOrNull { it.seq == seq.toLong() } else good.lastOrNull()
    return record?.uri?.let { FileToRestore(RestoreSource.BACKUP, it) to record.isProtected }
}
