// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePage
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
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
    private val derived: DerivedDatabase,
    private val user: UserDatabase,
    private val writer: MessageWriter,
    private val clock: PhoneClock,
    private val pageSize: Int = PAGE,
) {
    private val running = Mutex()
    private val now = MutableStateFlow<ImportProgress?>(null)

    val progress: Flow<ImportProgress> =
        flow { emitAll(now.map { it ?: stored() }) }.distinctUntilChanged()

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
        val finished = derived.dao().state(SyncKey.IMPORT_FINISHED)
        val total = derived.dao().state(SyncKey.IMPORT_TOTAL)?.toIntOrNull()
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
        var position = positionFrom(derived.dao().state(SyncKey.IMPORT_POSITION))
        var end: ImportEnd? = null
        while (end == null) {
            coroutineContext.ensureActive()
            if (shouldStop()) {
                end = ImportEnd.PAUSED
            } else {
                now.value = ImportProgress.Running(done(total), total)
                when (val answer = store.newestFirst(position, pageSize)) {
                    is StoreAnswer.Rows -> {
                        end = write(answer.value)
                        position = answer.value.next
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
    private suspend fun write(page: StorePage): ImportEnd? {
        val state =
            buildMap {
                put(SyncKey.IMPORT_POSITION, positionText(page.next))
                if (page.isLast) put(SyncKey.IMPORT_FINISHED, clock.nowMs().toString())
            }
        return when (writer.write(page.messages, Origin.IMPORT, state)) {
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
        val told = user.dao().info()?.importedAt != null
        val state = mapOf(SyncKey.IMPORT_FINISHED to finished)
        return if (told || writer.write(emptyList(), Origin.IMPORT, state) == WriteResult.WRITTEN) {
            ImportEnd.FINISHED
        } else {
            ImportEnd.FAILED
        }
    }

    private suspend fun done(total: Int) = minOf(derived.dao().count(), total)

    private suspend fun stored(): ImportProgress {
        val finished = derived.dao().state(SyncKey.IMPORT_FINISHED) != null
        val total = derived.dao().state(SyncKey.IMPORT_TOTAL)?.toIntOrNull()
        return when {
            finished -> ImportProgress.Finished
            total == null -> ImportProgress.NotStarted
            else -> ImportProgress.Paused(done(total), total)
        }
    }
}
