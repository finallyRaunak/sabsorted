// user.db as fetching uses it. Each function answers null when it cannot be opened, read or written.

package com.itoolverse.sabsorted.messaging.mms

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.store.WaitingNotice
import com.itoolverse.sabsorted.data.user.DownloadDao
import com.itoolverse.sabsorted.data.user.DownloadRow
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import kotlin.random.Random

private const val MILLIS_IN_SECOND = 1_000L

/** One picture message on its way: the operation and what is kept of the download. */
internal class Download(
    val operation: OperationRow,
    val row: DownloadRow,
) {
    val id get() = row.operationId
    val state get() = row.state
    val isOver get() = operation.state == OperationState.DONE

    fun isOf(notice: WaitingNotice) =
        notice.id == row.providerId &&
            notice.transactionId == row.transactionId &&
            notice.contentLocation == row.contentLocation

    fun change(
        state: DownloadState = this.state,
        row: DownloadRow.() -> DownloadRow = { this },
        operation: OperationRow.() -> OperationRow = { this },
    ) = Download(this.operation.operation(), this.row.row().copy(state = state))
}

/** Tells a row that is not there from a database that does not answer. */
internal class Found(
    val download: Download?,
)

internal class DownloadRecords(
    private val databases: DatabaseAccess,
    private val owner: String,
    private val clock: () -> Long,
) {
    private suspend fun <T : Any> read(work: suspend (DownloadDao) -> T?): T? =
        orNull { databases.user { work(it.downloads()) } }

    private suspend fun <T : Any> write(work: suspend (DownloadDao) -> T?): T? =
        orNull { databases.user { db -> db.withWriteTransaction { work(db.downloads()) } } }

    private suspend fun DownloadDao.with(row: DownloadRow?): Download? =
        row?.let { found -> operation(found.operationId)?.let { Download(it, found) } }

    suspend fun all(): List<Download>? = read { dao -> dao.all().mapNotNull { dao.with(it) } }

    suspend fun ofNotice(providerId: Long): Found? = read { Found(it.with(it.ofNotice(providerId))) }

    suspend fun ofOperation(id: Long): Found? = read { Found(it.with(it.ofOperation(id))) }

    /** A new operation in MMS_WAITING, unless the notice has one. */
    suspend fun create(notice: WaitingNotice) {
        write { dao ->
            if (dao.ofNotice(notice.id) != null) return@write Unit
            // Random, so that a rebuilt user.db never gives an id that an old request still names.
            val id = Random.nextLong(1, Long.MAX_VALUE)
            val now = clock()
            dao.insertOperation(
                OperationRow(id, OperationType.MMS_DOWNLOAD, OperationState.WAITING, owner, now, now),
            )
            dao.insert(
                DownloadRow(
                    operationId = id,
                    providerId = notice.id,
                    transactionId = notice.transactionId,
                    contentLocation = notice.contentLocation,
                    simSubId = notice.subId,
                    state = DownloadState.MMS_WAITING,
                    expiresAt = notice.expiresAtSeconds?.times(MILLIS_IN_SECOND),
                ),
            )
        }
    }

    /**
     * Writes [after] over [before], only while the state is still the one [before] names. Null when it was not
     * written, and then the step stops (DATA-35).
     */
    suspend fun save(
        before: Download,
        after: Download,
    ): Download? =
        write { dao ->
            if (dao.move(before.id, before.state, after.state) != 1) return@write null
            dao.update(after.row)
            dao.updateOperation(after.operation)
            after
        }

    /** False when the rows are still there. */
    suspend fun remove(download: Download): Boolean =
        write { dao ->
            dao.delete(download.id)
            dao.deleteOperation(download.id)
        } != null
}
