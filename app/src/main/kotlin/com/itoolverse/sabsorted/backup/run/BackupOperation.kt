// The one backup operation of user.db (DATA-30).

package com.itoolverse.sabsorted.backup.run

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import java.util.UUID
import kotlin.random.Random

private val UNFINISHED = setOf(OperationState.WAITING, OperationState.RUNNING, OperationState.PAUSED)

internal class BackupOperation(
    private val databases: DatabaseAccess,
    private val now: () -> Long,
) {
    /** Tells this process from one that died while it held an operation. */
    private val owner = UUID.randomUUID().toString()

    /**
     * Joins the unfinished one or makes one, and takes it. Its `created_at` is when a backup was first wanted
     * since the last good one.
     */
    suspend fun start(): OperationRow =
        databases.requireUser { db ->
            db.withWriteTransaction {
                val dao = db.backups()
                val old = dao.operation()
                if (old != null && old.state in UNFINISHED) {
                    dao.move(old.id, old.state, OperationState.RUNNING, owner, now(), null)
                    old
                } else {
                    dao.deleteOperations()
                    val since = old?.takeIf { it.state == OperationState.FAILED }?.createdAt ?: now()
                    val made =
                        OperationRow(
                            Random.nextLong(1, Long.MAX_VALUE),
                            OperationType.BACKUP,
                            OperationState.RUNNING,
                            owner,
                            since,
                            now(),
                        )
                    dao.insertOperation(made)
                    made
                }
            }
        }

    suspend fun end(
        operation: OperationRow,
        state: OperationState,
        problem: BackupProblem?,
    ) {
        databases.requireUser {
            it.backups().move(operation.id, OperationState.RUNNING, state, owner, now(), problem?.name)
        }
    }
}
