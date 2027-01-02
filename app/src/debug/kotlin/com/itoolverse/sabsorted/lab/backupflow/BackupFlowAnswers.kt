// What the `bkp-*` commands answer, and what `bkp-seed` writes. Numbers, ids and fixed words only: never a
// message, a file's name or address, a passphrase or a key.

package com.itoolverse.sabsorted.lab.backupflow

import com.itoolverse.sabsorted.backup.restore.Looked
import com.itoolverse.sabsorted.backup.restore.RestoreProgress
import com.itoolverse.sabsorted.backup.run.BackupProblem
import com.itoolverse.sabsorted.backup.run.RunEnd
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.lab.data.Filled
import com.itoolverse.sabsorted.removal.RemovalWait
import java.io.File
import java.security.MessageDigest

/** Also written in `scripts/lab/bkp_marker.py`, which searches for it. Made up, and never sent over adb. */
internal const val LAB_PASSPHRASE = "zq7marker made up passphrase"

private const val MARK = "zq7marker"
private const val MINUTE_MS = 60_000L
private const val INCOMING_OF = 3

// Numbers that are never given out, of two countries, and a name, which can only be received from.
private val PEOPLE = listOf("+15550000001", "+447700900123")
private const val NAMED = "AD-MADEUP-S"

private val PAUSING =
    setOf(
        BackupProblem.NO_ROLE,
        BackupProblem.NO_KEY,
        BackupProblem.NO_FOLDER,
        BackupProblem.NEEDS_PERMISSION,
        BackupProblem.LOW_STORAGE,
        BackupProblem.LOW_WORKING_STORAGE,
    )

/** Which lanes have commands here. */
internal fun aboutAnswer(): Map<String, Any?> = mapOf("backup" to 1, "restore" to 1, "removal" to 1, "xml" to 1)

/** [end] is null when backup could not be turned on, or the passphrase was not taken. */
internal fun backupAnswer(
    end: RunEnd?,
    records: List<BackupFileRow>?,
): Map<String, Any?> {
    val problem = (end as? RunEnd.Failed)?.problem
    val word =
        when {
            end == RunEnd.Done -> "DONE"
            problem in PAUSING -> "PAUSED"
            else -> "FAILED"
        }
    val good = records?.lastOrNull { it.verifiedAt != null }
    return mapOf(
        "end" to word,
        "problem" to (problem?.name ?: if (end == RunEnd.Done) "NONE" else end?.javaClass?.simpleName ?: "NOT_SET"),
        "messages" to good?.messageCount,
        "protected" to good?.isProtected,
    )
}

/** [files]: the address and size of each file in the folder. An address is only matched, never told. */
internal fun stateAnswer(
    records: List<BackupFileRow>?,
    operation: OperationRow?,
    isRestoreRunning: Boolean,
    files: List<Pair<String, Long?>>,
    isRemoving: Boolean = false,
): Map<String, Any?> {
    val state = operation?.state?.takeIf { it != OperationState.DONE }?.name ?: "NONE"
    val answer =
        mapOf(
            "backup" to state,
            "restore" to if (isRestoreRunning) "RUNNING" else "NONE",
            "removal" to if (isRemoving) "RUNNING" else "NONE",
            "files" to
                files.map { (uri, bytes) ->
                    mapOf("bytes" to bytes, "record" to records?.firstOrNull { it.uri == uri }?.seq)
                },
        )
    // Left out when unknown, so that it is never read as none.
    if (records == null) return answer
    return answer +
        mapOf(
            "unverified" to records.count { it.verifiedAt == null },
            "records" to
                records.map {
                    mapOf(
                        "seq" to it.seq,
                        "verified" to (it.verifiedAt != null),
                        "protected" to it.isProtected,
                        "messages" to it.messageCount,
                        "bytes" to it.bytes,
                        "needsAnswer" to it.needsAnswer,
                    )
                },
        )
}

/** [looked] is null when there was no file to look at; [progress] null when the restore was not begun. */
internal fun restoreAnswer(
    looked: Looked?,
    progress: RestoreProgress?,
): Map<String, Any?> {
    val (end, problem) =
        when {
            looked == null -> "NO_FILE" to null
            looked is Looked.Refused -> "REFUSED" to looked.problem.name
            looked is Looked.Unable -> "UNABLE" to looked.problem.name
            progress == null -> "NOT_BEGUN" to null
            else -> (progress.state?.name ?: "NOT_ENDED") to progress.problem?.name
        }
    val counts = (looked as? Looked.Ready)?.counts
    return mapOf(
        "end" to end,
        "state" to end,
        "problem" to (problem ?: "NONE"),
        "added" to progress?.added,
        "skipped" to progress?.skipped,
        "alreadyHere" to progress?.alreadyHere,
        "refused" to progress?.refused,
        "choicesSkipped" to progress?.choicesSkipped,
        "blockedSenders" to progress?.blockedSenders,
        "inFile" to counts?.inFile,
        "onPhone" to counts?.onPhone,
        "toAdd" to counts?.toAdd,
        "damaged" to (looked as? Looked.Ready)?.isDamaged,
    )
}

private const val DIGEST_BYTES = 6

/** The senders on the list [name], each by a digest of its key: the same on two phones, and no address. */
internal fun listedAnswer(
    name: String,
    keys: List<String>,
): List<String> =
    keys
        .map { key ->
            val digest = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
            name + ":" + digest.take(DIGEST_BYTES).joinToString("") { "%02x".format(it) }
        }.sorted()

/** [left]: how many of the messages asked for are still in the store. */
internal fun removeAnswer(
    left: Int,
    removed: Int,
    stopped: RemovalWait?,
): Map<String, Any?> {
    val end = if (left == 0) "DONE" else "FAILED"
    return mapOf("end" to end, "left" to left, "removed" to removed, "stopped" to (stopped?.name ?: "NONE"))
}

/** How many calls of parts the record holds now. */
internal fun callsIn(record: File): Int = if (record.isFile) record.readLines().size else 0

/** [sms] text messages and then [mms] picture messages, numbered from [start], a minute apart before [nowMs]. */
internal fun seedPlan(
    sms: Int,
    mms: Int,
    start: Int,
    nowMs: Long,
): List<Filled> =
    List(sms + mms) { index ->
        val isIncoming = index % INCOMING_OF != 0
        val address = PEOPLE[index % PEOPLE.size]
        Filled(
            address = if (isIncoming && index % INCOMING_OF == 1) NAMED else address,
            body = "msg %06d made up $MARK".format(start + index),
            dateMs = nowMs - (index + 1) * MINUTE_MS,
            incoming = isIncoming,
            isPicture = index >= sms,
        )
    }.map {
        // A picture message is from a number.
        if (it.isPicture && it.address == NAMED) {
            Filled(PEOPLE.first(), it.body, it.dateMs, it.incoming, isPicture = true)
        } else {
            it
        }
    }
