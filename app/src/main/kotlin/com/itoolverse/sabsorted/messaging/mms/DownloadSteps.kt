// The fetching of one download, from what is in user.db, in the files and in Android's store (DATA-20). Every
// function here and in StoreSteps is called under the download lock.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.WaitingNotice
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.messaging.mms.pdu.isFetchable

/** An unreadable file is fetched again this often, and then only by hand. */
private const val UNREADABLE_TRIES = 3
private const val HTTP_NOT_FOUND = 404
private const val HTTP_GONE_CODE = 410
private val HTTP_GONE = setOf(HTTP_NOT_FOUND, HTTP_GONE_CODE)

private const val ERROR_ADDRESS = "address"
private const val ERROR_FETCH = "fetch"
private const val ERROR_FILE = "file"

/**
 * What Android is asked to fetch. Some networks leave the address of a notice open, ending in "=", for the
 * transaction id to be added. Always made from the stored address, and an address that ends with the id is left
 * alone: another app may have completed it, and the id may itself end in "=".
 */
internal fun fetchAddress(
    location: String,
    transactionId: String?,
    appends: Boolean,
): String {
    val isOpen = appends && location.endsWith('=')
    val missing = transactionId?.takeUnless { it.isEmpty() || location.endsWith(it) }
    return if (isOpen && missing != null) location + missing else location
}

@Suppress("TooManyFunctions", "ReturnCount") // One for each step; each stops where nothing is known or written.
internal class DownloadSteps(
    private val parts: DownloadParts,
    private val records: DownloadRecords,
    private val schedule: DownloadSchedule,
) {
    val acknowledge = Acknowledge(parts, records) { schedule.isLocalOnly }
    val store = StoreSteps(parts, records, acknowledge)

    /** Goes on with one download as far as it can now. */
    suspend fun advance(
        download: Download,
        byPerson: Boolean,
    ) {
        if (!parts.access.isReady()) return
        // A delete that has not finished: nothing is resumed for this message.
        if (parts.isBeingDeleted(download.row.providerId)) return
        if (download.state == DownloadState.MMS_READY) {
            acknowledge.due(download)
            return
        }
        val notices = store.notices() ?: return
        val notice = notices.firstOrNull { download.isOf(it) }
        if (store.isWritten(download, notice)) return
        val file = store.best(download, allowCut = download.state == DownloadState.MMS_UNSAVED)
        if (file != null) {
            store.write(download, notice, file)
        } else if (download.state == DownloadState.MMS_DOWNLOADING) {
            if (isLost(download)) toWaiting(download)?.let { advance(it, byPerson) }
        } else if (notice == null) {
            store.retire(download)
        } else {
            askAgain(download, notice, byPerson)
        }
    }

    private suspend fun askAgain(
        download: Download,
        notice: WaitingNotice,
        byPerson: Boolean,
    ) {
        val isOpen = download.state == DownloadState.MMS_WAITING || download.state == DownloadState.MMS_FAILED
        val isStored = download.state == DownloadState.MMS_UNSAVED
        when {
            isStored -> Unit
            !byPerson && isOpen && isExpired(download) -> store.giveUp(download, notice, DownloadState.MMS_EXPIRED)
            byPerson || (!schedule.isLocalOnly && isAllowed(download) && isDue(download)) -> fetch(download)
        }
    }

    fun isExpired(download: Download) = download.row.expiresAt?.let { it < parts.clock() } == true

    /** Whether it may be fetched without being asked for. */
    suspend fun isAllowed(download: Download): Boolean {
        val choices = parts.choices() ?: return false
        val isRoamingAllowed = choices.isAllowedRoaming || !parts.port.isRoaming(download.row.simSubId)
        return choices.isAutomatic && isRoamingAllowed
    }

    private fun isDue(download: Download): Boolean {
        val now = parts.clock()
        val next = download.operation.nextTry(now)
        return when (download.state) {
            DownloadState.MMS_WAITING -> next == null || next <= now
            DownloadState.MMS_FAILED -> next != null && next <= now
            else -> false
        }
    }

    fun runningMs(download: Download): Long = parts.port.elapsedMs() - (download.row.askedElapsed ?: 0)

    private fun isLost(download: Download): Boolean =
        download.row.askedElapsed == null ||
            download.row.bootCount != parts.port.bootCount() ||
            runningMs(download) !in 0 until LOST_AFTER_MS

    private suspend fun toWaiting(download: Download): Download? {
        val after =
            download.change(DownloadState.MMS_WAITING, operation = {
                copy(state = OperationState.WAITING, nextTryAt = updatedAt + delayMs(attempts))
            })
        return records.save(download, after)
    }

    private suspend fun fetch(download: Download) {
        val location = download.row.contentLocation
        val attempt = download.operation.attempts + 1
        val name = fetchFiles(download.id) + attempt
        val after =
            download.change(
                DownloadState.MMS_DOWNLOADING,
                row = {
                    copy(
                        pduFile = name,
                        isReported = false,
                        askedElapsed = parts.port.elapsedMs(),
                        bootCount = parts.port.bootCount(),
                    )
                },
                operation = {
                    copy(
                        state = OperationState.RUNNING,
                        attempts = attempt,
                        updatedAt = parts.clock(),
                        nextTryAt = null,
                        errorCode = null,
                    )
                },
            )
        val saved = records.save(download, after) ?: return
        if (!isFetchable(location)) {
            failed(saved, ERROR_ADDRESS, retries = false)
            return
        }
        // The job that finds a lost result is there before Android is asked. Inside the job it is the run itself,
        // which WorkManager starts again if it dies, and which plans once at its end.
        if (!schedule.isInJob) schedule.plan(listOf(Due(parts.clock() + LOST_AFTER_MS, needsNetwork = false)))
        val address = MmsAddress(saved.id, attempt)
        val subId = saved.row.simSubId
        var appends = false
        // A setting that cannot be read changes nothing.
        asked { appends = parts.port.appendsTransactionId(subId) }
        val url = fetchAddress(location, saved.row.transactionId, appends)
        if (!asked { parts.port.fetch(url, name, subId, address) }) {
            failed(saved, ERROR_FETCH, retries = true)
        }
    }

    private suspend fun failed(
        download: Download,
        error: String,
        retries: Boolean,
    ) {
        val now = parts.clock()
        val after =
            download.change(DownloadState.MMS_FAILED, operation = {
                copy(
                    state = OperationState.WAITING,
                    updatedAt = now,
                    nextTryAt = (now + delayMs(attempts)).takeIf { retries },
                    errorCode = error,
                )
            })
        records.save(download, after)
    }

    /** What Android said of the fetch [address] names. */
    suspend fun fetched(
        address: MmsAddress,
        result: MmsResult,
    ) {
        val name = fetchFiles(address.operationId) + address.attempt
        // With no answer from user.db the file stays.
        val found = records.ofOperation(address.operationId) ?: return
        parts.port.release(name)
        var download = found.download
        if (download == null || download.state == DownloadState.MMS_READY) {
            parts.files.delete(name)
            return
        }
        val isCurrent = address.attempt == download.operation.attempts
        // The file Android vouched for is remembered. One of an old attempt never takes the place of another.
        if (result.isSent && (isCurrent || !download.row.isReported)) {
            download =
                records.save(download, download.change(row = { copy(pduFile = name, isReported = true) })) ?: return
        }
        if (parts.access.isReady() &&
            !parts.isBeingDeleted(download.row.providerId)
        ) {
            use(download, name, result, isCurrent)
        }
    }

    private suspend fun use(
        download: Download,
        name: String,
        result: MmsResult,
        isCurrent: Boolean,
    ) {
        val notices = store.notices() ?: return
        val notice = notices.firstOrNull { download.isOf(it) }
        if (store.isWritten(download, notice)) return
        val file = parts.files.fetched(name, result.isSent)
        val isAwaited = isCurrent && download.state == DownloadState.MMS_DOWNLOADING
        when {
            file is FetchedFile.Whole -> {
                store.write(download, notice, file.read)
            }

            !isAwaited -> {
                return
            }

            notice == null -> {
                store.retire(download)
            }

            file == FetchedFile.Gone || result.httpStatus in HTTP_GONE -> {
                store.giveUp(
                    download,
                    notice,
                    DownloadState.MMS_GONE,
                )
            }

            isExpired(download) -> {
                store.giveUp(download, notice, DownloadState.MMS_EXPIRED)
            }

            else -> {
                failed(download, ERROR_FILE, retries(download, file))
            }
        }
    }

    private fun retries(
        download: Download,
        file: FetchedFile,
    ) = when (file) {
        FetchedFile.TooLarge -> false
        FetchedFile.Unreadable -> download.operation.attempts < UNREADABLE_TRIES
        else -> true
    }
}
