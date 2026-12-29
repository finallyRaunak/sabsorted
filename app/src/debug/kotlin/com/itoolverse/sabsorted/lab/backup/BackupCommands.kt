// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import android.content.Context
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

private const val MIN_PASSPHRASE = 8

private fun passphrase(args: Bundle): String {
    val passphrase = args.getString("passphrase").orEmpty()
    require(passphrase.length >= MIN_PASSPHRASE)
    return passphrase
}

private fun command(
    name: String,
    run: (Context, Bundle, LabLog) -> Unit,
): LabCommand =
    object : LabCommand {
        override val name = name

        override fun run(
            context: Context,
            args: Bundle,
            log: LabLog,
        ) = run(context, args, log)
    }

private fun attachmentBytes(args: Bundle): Int {
    val bytes = args.getInt("attach_kb", DEFAULT_ATTACHMENT_KIB).toLong() * BYTES_PER_KIB
    require(bytes in 0..MAX_ATTACHMENT_BYTES)
    return bytes.toInt()
}

/** `backup_write`: derive, write and check now. */
private fun write(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    runCatching {
        val key = BackupKey.create(passphrase(args))
        backUp(context, key, args.getInt("count", DEFAULT_COUNT), attachmentBytes(args), log)
    }.onFailure { logFailure(log, WAY_WRITE, it) }
}

/** `backup_schedule`: store the wrapped key and queue the unattended run. */
private fun schedule(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    runCatching {
        StoredKey(context).save(BackupKey.create(passphrase(args)))
        LabBackupWorker.schedule(context, args.getInt("count", DEFAULT_COUNT), attachmentBytes(args))
    }.onFailure { logFailure(log, WAY_WRITE, it) }
}

/** `backup_find`: what each way shows, and whether its newest file opens. */
private fun find(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val passphrase = args.getString("passphrase")
    findAndOpen(log, WAY_MEDIA_STORE, passphrase) { BackupFolder.findByMediaStore(context) }
    findAndOpen(log, WAY_PATH, passphrase) { BackupFolder.findByPath() }
    BackupFolder.grantedTree(context)?.let { tree ->
        findAndOpen(log, WAY_TREE, passphrase) { BackupFolder.findInTree(context, tree) }
    }
}

/** `backup_open`: a file the script has put under `files/lab/`. */
private fun open(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val file = File(File(context.filesDir, "lab"), args.getString("file") ?: "restore.ssbak")
    if (!file.isFile) {
        log.add(LabArea.BACKUP, LabStep.ERROR, id = WAY_FILE, value = ERROR_NO_FILE)
        return
    }
    openAndLog(log, WAY_FILE, args.getString("passphrase").orEmpty()) { file.inputStream() }
}

/** The id of a RESULT of `backup_timing`. */
private const val MILLIS = 1L
private const val JAVA_PEAK_KIB = 2L
private const val PSS_PEAK_KIB = 3L
private const val HEAP_LIMIT_KIB = 4L
private const val KEY_PRINT = 5L
private const val JAVA_BEFORE_KIB = 6L
private const val PSS_BEFORE_KIB = 7L

private const val SAMPLE_MILLIS = 5L
private const val PSS_EVERY = 10
private const val TIMING_SALT_BYTES = 16

private fun javaUsedKib() = with(Runtime.getRuntime()) { (totalMemory() - freeMemory()) / BYTES_PER_KIB }

/** `backup_timing`: one Argon2id in this process, with its time and the peaks seen while it ran. */
private fun timing(
    args: Bundle,
    log: LabLog,
) {
    val standard = Argon2Settings.DEFAULT
    val settings =
        Argon2Settings(
            args.getInt("memory_kib", standard.memoryKib),
            args.getInt("iterations", standard.iterations),
            args.getInt("lanes", standard.lanes),
        )

    fun result(
        id: Long,
        value: Long,
    ) = log.add(LabArea.BACKUP, LabStep.RESULT, id = id, value = value)

    // First, so that they are on disk even if the process dies in the derivation.
    result(HEAP_LIMIT_KIB, Runtime.getRuntime().maxMemory() / BYTES_PER_KIB)
    var javaPeak = javaUsedKib()
    var pssPeak = Debug.getPss()
    result(JAVA_BEFORE_KIB, javaPeak)
    result(PSS_BEFORE_KIB, pssPeak)

    val done = AtomicBoolean()
    val sampler =
        thread {
            var round = 0
            while (!done.get()) {
                javaPeak = maxOf(javaPeak, javaUsedKib())
                if (round++ % PSS_EVERY == 0) pssPeak = maxOf(pssPeak, Debug.getPss())
                Thread.sleep(SAMPLE_MILLIS)
            }
        }
    val started = SystemClock.elapsedRealtime()
    val key =
        runCatching {
            val salt = ByteArray(TIMING_SALT_BYTES) { it.toByte() }
            BackupKey.derive("made up passphrase", salt, settings)
        }
    val millis = SystemClock.elapsedRealtime() - started
    done.set(true)
    sampler.join()

    key
        .onSuccess {
            result(MILLIS, millis)
            result(JAVA_PEAK_KIB, maxOf(javaPeak, javaUsedKib()))
            result(PSS_PEAK_KIB, pssPeak)
            // The check value, not the key: it shows whether two devices derive the same.
            result(
                KEY_PRINT,
                java.nio.ByteBuffer
                    .wrap(BackupKey.keyCheck(it))
                    .long,
            )
        }.onFailure { logFailure(log, WAY_WRITE, it) }
}

val backupCommands: List<LabCommand> =
    listOf(
        command("backup_write", ::write),
        command("backup_schedule", ::schedule),
        command("backup_find", ::find),
        command("backup_open", ::open),
        command("backup_timing") { _, args, log -> timing(args, log) },
    )
