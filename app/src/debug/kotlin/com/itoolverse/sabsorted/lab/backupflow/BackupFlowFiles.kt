// `bkp-read`, which opens every good backup whole, and `bkp-release`, which takes back the grants of picked folders.

package com.itoolverse.sabsorted.lab.backupflow

import android.content.Intent
import androidx.core.net.toUri
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.Unlock

/** Every record marked good, read to its end and deciphered, by the app's own reader. */
internal suspend fun Call.readWhole(): Map<String, Any?> {
    val reader = BackupReader()
    val good = records().orEmpty().filter { it.verifiedAt != null }
    return mapOf(
        "read" to
            good.map { record ->
                val uri = checkNotNull(record.uri).toUri()
                val unlock =
                    if (record.isProtected) Unlock.Passphrase(LAB_PASSPHRASE.toCharArray()) else Unlock.None
                var records = 0
                val end =
                    runCatching {
                        reader.read({ checkNotNull(context.contentResolver.openInputStream(uri)) }, unlock) {
                            records++
                        }
                    }
                val ended = end.getOrNull()
                mapOf(
                    "seq" to record.seq,
                    "end" to (ended?.javaClass?.simpleName ?: end.exceptionOrNull()?.javaClass?.simpleName),
                    "messages" to (ended as? ReadEnd.Complete)?.messages,
                    "recorded" to record.messageCount,
                    "records" to records,
                )
            },
    )
}

internal fun Call.release(): Map<String, Any?> {
    val held = context.contentResolver.persistedUriPermissions
    held.forEach {
        context.contentResolver.releasePersistableUriPermission(
            it.uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }
    return mapOf("released" to held.size)
}
