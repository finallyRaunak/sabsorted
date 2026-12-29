// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePage
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/** Why a run of the import ended. Only [FINISHED] means that all was read. */
enum class ImportEnd {
    FINISHED,

    /** It was asked to stop between two pages. */
    PAUSED,
    NO_ACCESS,
    FAILED,
}

/**
 * Reads in the messages that were on the phone already, newest first, a page at a time. Its place is saved
 * with each page, so a run that ends early goes on from there.
 */
@Suppress("LongParameterList") // What it reads and writes.
class FirstImport(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val writer: MessageWriter,
    private val clock: PhoneClock,
    private val pageSize: Int = PAGE,
) {
    private val running = Mutex()
    private val now = MutableStateFlow<ImportProgress?>(null)

    /**
     * Says nothing while derived.db cannot be read and no run is there to say. What it holds is read again when
     * it is written, and in a derived.db that replaced the one before.
     */
    val progress: Flow<ImportProgress> =
        combine(now, databases.observeDerived { it.syncWrites() }) { running, written ->
            running ?: written?.let { stored() }
        }.filterNotNull().distinctUntilChanged()

    /** One run at a time. [shouldStop] is asked before each page. Throws only when cancelled. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    suspend fun run(shouldStop: () -> Boolean = { false }): ImportEnd =
        running.withLock {
            try {
                pages(shouldStop)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                ImportEnd.FAILED
            } finally {
                // From here on the database says how far it is.
                now.value = null
                // Also when cancelled: this can wait for a new message that reads the senders.
                withContext(NonCancellable) { writer.importEnded() }
            }
        }

    private suspend fun pages(shouldStop: () -> Boolean): ImportEnd {
        val (finished, total) =
            databases.requireDerived {
                it.dao().state(SyncKey.IMPORT_FINISHED) to it.dao().state(SyncKey.IMPORT_TOTAL)?.toIntOrNull()
            }
        return when {
            finished != null -> recordedFinished(finished)
            total != null -> readFrom(total, shouldStop)
            else -> start()?.let { readFrom(it, shouldStop) } ?: notStarted()
        }
    }

    private suspend fun readFrom(
        total: Int,
        shouldStop: () -> Boolean,
    ): ImportEnd {
        var saved = databases.requireDerived { it.dao().state(SyncKey.IMPORT_POSITION) }
        var position = positionFrom(saved)
        var end: ImportEnd? = null
        while (end == null) {
            coroutineContext.ensureActive()
            if (shouldStop()) {
                end = ImportEnd.PAUSED
            } else {
                now.value = ImportProgress.Running(done(total), total)
                when (val answer = store.newestFirst(position, pageSize)) {
                    is StoreAnswer.Rows -> {
                        // Both are of the derived.db the place was read from, and of no new one.
                        val from = mapOf(SyncKey.IMPORT_TOTAL to total.toString(), SyncKey.IMPORT_POSITION to saved)
                        end = write(answer.value, from)
                        position = answer.value.next
                        saved = positionText(position)
                    }

                    StoreAnswer.NoAccess -> {
                        end = ImportEnd.NO_ACCESS
                    }

                    StoreAnswer.Failed -> {
                        end = ImportEnd.FAILED
                    }
                }
            }
        }
        return end
    }

    // Null while there are more pages to read. The page and the place after it are saved together.
    private suspend fun write(
        page: StorePage,
        from: Map<SyncKey, String?>,
    ): ImportEnd? {
        val state =
            buildMap {
                put(SyncKey.IMPORT_POSITION, positionText(page.next))
                if (page.isLast) put(SyncKey.IMPORT_FINISHED, clock.nowMs().toString())
            }
        return when (writer.write(page.messages, Origin.IMPORT, state, from)) {
            WriteResult.NO_ACCESS -> ImportEnd.NO_ACCESS
            WriteResult.FAILED -> ImportEnd.FAILED
            WriteResult.WRITTEN, WriteResult.UNARCHIVE_PENDING -> ImportEnd.FINISHED.takeIf { page.isLast }
        }
    }

    // The highest ids are noted before anything is read: what arrives later is above them, and is not missed.
    private suspend fun start(): Int? {
        val highest = (store.highestIds() as? StoreAnswer.Rows)?.value
        val count = (store.count() as? StoreAnswer.Rows)?.value
        val saved =
            highest != null &&
                count != null &&
                writer.write(
                    emptyList(),
                    Origin.IMPORT,
                    mapOf(
                        SyncKey.HIGHEST_SMS_ID to highest.sms.toString(),
                        SyncKey.HIGHEST_MMS_ID to highest.mms.toString(),
                        SyncKey.IMPORT_TOTAL to count.toString(),
                    ),
                ) == WriteResult.WRITTEN
        return count.takeIf { saved }
    }

    private suspend fun notStarted(): ImportEnd =
        when (store.count()) {
            StoreAnswer.NoAccess -> ImportEnd.NO_ACCESS
            is StoreAnswer.Rows, StoreAnswer.Failed -> ImportEnd.FAILED
        }

    // A user.db that does not know of the finished import is told, so that a loss of derived.db is noticed.
    private suspend fun recordedFinished(finished: String): ImportEnd {
        val told = databases.requireUser { it.dao().info()?.importedAt != null }
        val state = mapOf(SyncKey.IMPORT_FINISHED to finished)
        return if (told || writer.write(emptyList(), Origin.IMPORT, state, state) == WriteResult.WRITTEN) {
            ImportEnd.FINISHED
        } else {
            ImportEnd.FAILED
        }
    }

    private suspend fun done(total: Int) = databases.requireDerived { minOf(it.dao().count(), total) }

    private suspend fun stored(): ImportProgress? =
        databases.derived {
            val finished = it.dao().state(SyncKey.IMPORT_FINISHED) != null
            val total = it.dao().state(SyncKey.IMPORT_TOTAL)?.toIntOrNull()
            progressOf(it, finished, total)
        }

    private suspend fun progressOf(
        derived: DerivedDatabase,
        finished: Boolean,
        total: Int?,
    ): ImportProgress =
        when {
            finished -> ImportProgress.Finished
            total == null -> ImportProgress.NotStarted
            else -> ImportProgress.Paused(minOf(derived.dao().count(), total), total)
        }
}

// A new object each time: two writes are two changes.
private fun DerivedDatabase.syncWrites(): Flow<Any> = invalidationTracker.createFlow("sync_state").map { Any() }
