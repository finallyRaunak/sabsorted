// user.db: found, checked, set aside when damaged, and made when there is none. It is never removed, never
// written over, and never replaced without the person being told (DATA-39).

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.CancellationException
import java.io.File
import java.nio.file.Files

/** Not safe for calls at once: the caller opens one database at a time. */
@Suppress("LongParameterList") // Each is one thing the outside world gives.
internal class DecisionsFile(
    private val file: File,
    damaged: File,
    private val derived: File,
    private val phoneState: PhoneStateRepository,
    private val clock: () -> Long,
    private val newGenerationId: () -> String,
    private val driver: SQLiteDriver,
    private val files: SafeFiles,
    private val onReplaced: () -> Unit,
) {
    private val marker = DamageMarker(file, damaged, files)
    private val folder = files.folderOf(file)

    /** Damage was met and the file has not been moved yet. */
    private var broken = false

    private var movedOnOpen = false

    /** A damaged one was set aside, and its successor not yet made. */
    private var isSetAside = false

    /** `quick_check` has passed in this process. */
    private var checked = false

    @Volatile var settingAside = false
        private set

    /** Null when there is no database to be had now; the next call tries again. */
    suspend fun open(): Opened<UserDatabase>? =
        orNull {
            folder.mkdirs()
            // A second time for a file that was found damaged only as Room opened it, and has been moved.
            openWhenReady() ?: if (movedOnOpen) openWhenReady() else null
        }

    private suspend fun openWhenReady(): Opened<UserDatabase>? {
        movedOnOpen = false
        return if (ready()) openExisting() else null
    }

    /** Called with the database closed. */
    suspend fun setAsideDamaged() {
        broken = true
        // When this fails, the next open does it.
        orNull { setAside() }
    }

    /** True when a whole user.db is at its place. */
    private suspend fun ready(): Boolean {
        if (toBeSetAside() && !setAside()) return false
        return file.exists() || create()
    }

    private fun toBeSetAside(): Boolean =
        when {
            broken || marker.pending() -> true

            file.exists() -> isDamaged()

            // A log or journal without its database is all that is left of one.
            else -> databaseFiles(file).any { it.exists() }
        }

    private suspend fun openExisting(): Opened<UserDatabase>? {
        val health = Health()
        val database = openUser(file.path, DamageWatch(driver, health))
        var opened = false
        try {
            database.dao().ensureInfo(newGenerationId())
            opened = !health.spent
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // Damage is answered with null below.
        ) {
            if (!health.damaged) throw e
        } finally {
            if (!opened) {
                database.close()
                if (health.damaged) {
                    setAsideDamaged()
                    movedOnOpen = !broken
                }
            }
        }
        return if (opened) Opened(database, health) else null
    }

    private suspend fun setAside(): Boolean {
        settingAside = true
        try {
            val done = marker.setAside { tell() }
            if (done) {
                broken = false
                isSetAside = true
            }
            return done
        } finally {
            settingAside = false
        }
    }

    // The limit of the bin was confirmed for entries that are gone: nothing is removed until it is confirmed again.
    private suspend fun tell() =
        phoneState.update {
            it.copy(userDataSetAsideAt = clock(), purgeSuspended = true, confirmedBinLimit = null)
        }

    /**
     * Asked of the file itself before Room sees it: Room would make its tables in an empty one, which would
     * then pass for healthy. Every user.db made here holds its tables before it gets its name.
     */
    private fun isDamaged(): Boolean {
        // Throws where File.length() would answer 0 and a readable file would look empty.
        if (Files.size(file.toPath()) == 0L) return true
        return try {
            driver.open(file.path).use { connection ->
                connection.userVersion() == 0L
            } || (!checked && quickCheckProvesDamage { driver.open(file.path) }.also { checked = !it })
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // Only damage is handled here.
        ) {
            if (!isDamage(e)) throw e
            true
        }
    }

    /**
     * Made under another name and renamed when whole, so that a death half way leaves no user.db rather than
     * an empty one. False when the person would have to be told and cannot be.
     */
    private suspend fun create(): Boolean {
        val fresh = File(file.path + ".new")
        val leftOvers = databaseFiles(fresh)
        leftOvers.forEach(files::delete)
        val replaces = namesAGeneration(derived, driver)
        // Watched for a rollback that fails, which Room would otherwise wait on for ever.
        val database = openUser(fresh.path, DamageWatch(driver, Health()))
        try {
            database.dao().ensureInfo(newGenerationId())
        } finally {
            database.close()
        }
        if (replaces && !tell()) return false
        leftOvers.drop(1).forEach(files::delete)
        files.sync(fresh)
        files.move(fresh, file)
        files.sync(folder)
        if (replaces || isSetAside) {
            isSetAside = false
            onReplaced()
        }
        return true
    }
}

/** Derived data that holds a `generation_id` was built from a user.db. Damaged, it may have held one. */
private fun namesAGeneration(
    derived: File,
    driver: SQLiteDriver,
): Boolean {
    if (derived.length() == 0L) return false
    return try {
        driver.open(derived.path).use {
            it.rows("SELECT value FROM sync_state WHERE `key` = '${SyncKey.GENERATION_ID.name}'").isNotEmpty()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("TooGenericExceptionCaught") e: Exception, // A file without the table answers no.
    ) {
        if (isNotNow(e)) throw e
        isDamage(e)
    }
}

internal fun SQLiteConnection.rows(sql: String): List<String> =
    prepare(sql).use { statement ->
        buildList { while (statement.step()) add(statement.getText(0)) }
    }

internal fun SQLiteConnection.userVersion(): Long =
    prepare("PRAGMA user_version").use {
        it.step()
        it.getLong(0)
    }

/** A failure leaves the files as they are; the caller gets nothing and may try again. */
internal suspend fun <T> orNull(work: suspend () -> T?): T? =
    try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception, // Never logged: DATA-6.
    ) {
        null
    }
