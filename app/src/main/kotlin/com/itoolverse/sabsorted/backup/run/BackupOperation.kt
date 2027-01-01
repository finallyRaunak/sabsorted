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
        databases.requireUser { db ->
            db.withWriteTransaction {
                val dao = db.backups()
                val moved = dao.move(operation.id, OperationState.RUNNING, state, owner, now(), problem?.name)
                if (moved > 0) dao.setAttempts(operation.id, 0)
            }
        }
    }

    /**
     * Ends the one that a process left while it ran. True the first time in a row: it is then to be made again.
     * Only for a caller that knows no run is going on.
     */
    suspend fun endLeft(): Boolean =
        databases.requireUser { db ->
            db.withWriteTransaction {
                val dao = db.backups()
                val left = dao.operation()?.takeIf { it.state == OperationState.RUNNING }
                if (left != null) {
                    dao.move(left.id, left.state, OperationState.WAITING, owner, now(), null)
                    dao.setAttempts(left.id, left.attempts + 1)
                }
                left?.attempts == 0
            }
        }

    /** Takes the one further try of a backup that was left. False when it was taken, or nothing is left. */
    suspend fun takeSecondTry(): Boolean =
        databases.requireUser { db ->
            db.withWriteTransaction {
                val dao = db.backups()
                val left = dao.operation()?.takeIf { it.state in UNFINISHED && it.attempts == 1 }
                if (left != null) dao.setAttempts(left.id, 2)
                left != null
            }
        }
}
