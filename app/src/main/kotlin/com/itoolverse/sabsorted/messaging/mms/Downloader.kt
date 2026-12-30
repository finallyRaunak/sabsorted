package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.AckState
import com.itoolverse.sabsorted.data.user.DownloadState
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/** What Android said of a fetch or of an answer. [httpStatus] is 0 when it told none. */
data class MmsResult(
    val isSent: Boolean,
    val httpStatus: Int = 0,
)

/**
 * Fetches picture messages (DATA-20). Every entry takes the one download lock, goes on as far as it can and
 * sets the job for what is left. Without the role nothing is fetched, written or removed.
 */
@Suppress("TooManyFunctions") // One for each entry, and what they share.
class Downloader(
    private val parts: DownloadParts,
) : Pictures {
    private val records = DownloadRecords(parts.databases, UUID.randomUUID().toString(), parts.clock)
    private val schedule = DownloadSchedule(parts.work, parts.clock)
    private val steps = DownloadSteps(parts, records, schedule)

    override suspend fun recover() =
        locked {
            parts.pictures.finishSenders()
            pass()
        }

    /** The job's run: as [recover], from inside the job. */
    suspend fun due(isStopped: () -> Boolean = { false }) =
        locked(isInJob = true) {
            if (!isStopped()) pass()
        }

    override suspend fun fetch(
        notice: MessageRef,
        byPerson: Boolean,
    ) = locked {
        if (parts.access.isReady()) {
            steps.store
                .notices()
                ?.firstOrNull { it.id == notice.id }
                ?.let { operationFor(it) }
            records.ofNotice(notice.id)?.download?.let { step(it.id, byPerson) }
        }
    }

    suspend fun result(
        address: MmsAddress,
        result: MmsResult,
    ) = locked {
        if (address.isAnswer) {
            records.ofOperation(address.operationId)?.download?.let { steps.acknowledge.result(it, result.isSent) }
        } else {
            steps.fetched(address, result)
        }
    }

    /**
     * For "Delete forever": ends the fetching of [message], which is a notice or the message written for one, and
     * removes its files and hidden rows. A notice left beside its stored message goes with it. [stillDue] is
     * asked under the download lock. False when the delete must not go on.
     */
    suspend fun end(
        message: MessageRef,
        stillDue: suspend () -> Boolean = { true },
    ): Boolean =
        message.kind != MessageKind.MMS ||
            locked {
                val all = if (parts.access.isReady() && stillDue()) records.all() else null
                all != null &&
                    all
                        .filter { it.state != DownloadState.MMS_READY && !it.isOver }
                        .filter { it.row.providerId == message.id || it.row.newProviderId == message.id }
                        .all { endOne(it, message.id) }
            }

    private suspend fun endOne(
        download: Download,
        messageId: Long,
    ): Boolean {
        val isGone =
            download.row.providerId == messageId ||
                steps.store.notices()?.let { notices ->
                    val beside = notices.firstOrNull { download.isOf(it) }
                    beside == null || parts.store.deleteNotice(beside)
                } == true
        return isGone && steps.store.retire(download)
    }

    // A notice with no operation gets one. One whose id another had before takes the id from the old operation.
    private suspend fun operationFor(notice: com.itoolverse.sabsorted.data.store.WaitingNotice) {
        val found = records.ofNotice(notice.id) ?: return
        val old = found.download
        if (old != null && !old.isOf(notice)) {
            steps.advance(old, byPerson = false)
            records.ofNotice(notice.id)?.download?.takeIf { !it.isOf(notice) }?.let {
                records.save(it, it.change(row = { copy(providerId = -operationId) }))
            }
        }
        if (!parts.isBeingDeleted(notice.id)) records.create(notice)
    }

    private suspend fun pass() {
        if (!parts.access.isReady()) return
        steps.store.notices()?.forEach { alone { operationFor(it) } }
        records
            .all()
            .orEmpty()
            .filterNot { it.isOver }
            .forEach { step(it.id, byPerson = false) }
        // Only where user.db answers: without it no file is known to be left over.
        alone {
            records.all()?.let { all -> steps.store.sweep(all.filter { it.state != DownloadState.MMS_READY }) }
        }
    }

    /** Goes on with one download, read anew as an earlier step may have changed it. */
    private suspend fun step(
        id: Long,
        byPerson: Boolean,
    ) {
        alone { records.ofOperation(id)?.download?.let { steps.advance(it, byPerson) } }
        alone { postpone(id) }
    }

    /**
     * One that is still due at once after its step could not go on: a delete that has not finished, a store that
     * gives no answer, a file that cannot be written. It waits a growing delay, or the job would run each minute.
     */
    private suspend fun postpone(id: Long) {
        val download = records.ofOperation(id)?.download ?: return
        val now = parts.clock()
        val due = dueOf(download)
        val isStuck = due != null && due.atMs <= now && !download.isOver
        if (!isStuck || !parts.access.isReady()) return
        val after = download.change(operation = { copy(updatedAt = now, nextTryAt = now + nextDelayMs(this)) })
        records.save(download, after)
    }

    /** What one download throws stops no other and not the plan. An Error is let through. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // It may quote a message.
    private suspend fun alone(work: suspend () -> Unit) {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // It is tried again with the next run.
        }
    }

    private suspend fun <T> locked(
        isInJob: Boolean = false,
        work: suspend () -> T,
    ): T =
        parts.lock.withLock {
            schedule.isInJob = isInJob
            try {
                try {
                    work()
                } finally {
                    // Also when an Error is on its way out.
                    plan()
                }
            } finally {
                schedule.isInJob = false
            }
        }

    private suspend fun plan() {
        if (!parts.access.isReady()) {
            schedule.plan(emptyList())
            return
        }
        // Where user.db does not answer, the job there is stays.
        val all = records.all() ?: return
        schedule.plan(all.filterNot { it.isOver }.mapNotNull { dueOrSoon(it) })
    }

    // One whose time cannot be told is looked at again soon.
    private suspend fun dueOrSoon(download: Download): Due? {
        var due: Due? = Due(parts.clock() + delayMs(1), needsNetwork = false)
        alone { due = dueOf(download) }
        return due
    }

    private suspend fun dueOf(download: Download): Due? {
        val now = parts.clock()
        val next = download.operation.nextTryAt
        return when (download.state) {
            DownloadState.MMS_READY -> {
                Due(next ?: now, needsNetwork = true).takeIf { download.row.ackState == AckState.DUE }
            }

            DownloadState.MMS_DOWNLOADING -> {
                val lostAt = now + LOST_AFTER_MS - steps.runningMs(download)
                Due(maxOf(lostAt, next ?: lostAt), needsNetwork = false)
            }

            DownloadState.MMS_UNSAVED -> {
                Due(next ?: now, needsNetwork = false)
            }

            DownloadState.MMS_WAITING -> {
                Due(next ?: now, needsNetwork = true).takeIf { steps.isAllowed(download) }
            }

            DownloadState.MMS_FAILED -> {
                next?.takeIf { steps.isAllowed(download) }?.let { Due(it, needsNetwork = true) }
            }

            // Only a message that the store has yet to take.
            DownloadState.MMS_EXPIRED, DownloadState.MMS_GONE -> {
                next?.let { Due(it, needsNetwork = false) }
            }
        }
    }
}
