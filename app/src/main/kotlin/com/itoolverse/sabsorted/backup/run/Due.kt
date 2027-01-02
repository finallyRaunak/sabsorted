// Why a backup is due while it is switched on.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.BackupHeader
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.user.BackupFileRow
import java.time.Instant

enum class DueFor { OVERDUE, PROTECTION, FOLDER }

internal class Due(
    private val parts: RunnerParts,
    private val reader: BackupReader = BackupReader(),
) {
    /**
     * Whether a backup is to be tried now: one is due, and was not tried for the same reason today. The try is
     * noted here, before it is made, so that one which ends the process is not made over and over.
     */
    suspend fun take(): Boolean {
        val why = why() ?: return false
        val today =
            Instant
                .ofEpochMilli(parts.clock.nowMs())
                .atZone(parts.clock.zone())
                .toLocalDate()
                .toEpochDay()
        val counts = parts.notes.counts.value
        val isTried = counts.triedFor == why && counts.triedDay == today
        if (!isTried) parts.notes.write(counts.copy(triedFor = why, triedDay = today))
        return !isTried
    }

    private suspend fun why(): DueFor? {
        val good = parts.databases.requireUser { db -> db.backups().all().filter { it.verifiedAt != null } }
        val last = good.lastOrNull()
        return when {
            // Whatever older ones are left.
            parts.notes.counts.value.isLastGone -> DueFor.FOLDER

            last == null || isOverdue(last.verifiedAt, parts.clock.nowMs()) -> DueFor.OVERDUE

            isOtherProtection(last) -> DueFor.PROTECTION

            !isAnyHere(good) -> DueFor.FOLDER

            else -> null
        }
    }

    // A lost key is no reason: nothing could be made with it.
    private fun isOtherProtection(last: BackupFileRow): Boolean =
        when (parts.keyFile.state()) {
            KeyState.OPEN -> last.isProtected
            KeyState.PROTECTED -> !last.isProtected || isOtherPassphrase(last)
            KeyState.NEVER_ON, KeyState.LOST -> false
        }

    // Another passphrase has another salt, which the file's header holds.
    private fun isOtherPassphrase(last: BackupFileRow): Boolean {
        val key = (parts.keyFile.read() as? Protection.Passphrase)?.key ?: return false
        val header = headerOf(last)
        return header != null && !header.salt.contentEquals(key.salt)
    }

    private fun headerOf(record: BackupFileRow): BackupHeader? =
        record.uri?.let { uri -> runCatching { parts.places.open(uri)?.use(reader::header) }.getOrNull() }

    private fun isAnyHere(good: List<BackupFileRow>): Boolean {
        val here =
            parts.places
                .find()
                .files
                .mapTo(HashSet()) { it.uri }
        return good.any { it.uri in here }
    }
}
