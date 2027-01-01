package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Query
import com.itoolverse.sabsorted.data.model.MessageKind

/** What is asked of user.db for removals. */
@Dao
abstract class RemovalDao {
    @Query("SELECT * FROM delete_item")
    abstract suspend fun all(): List<DeleteItemRow>

    /** Whether the message at this id is an item, not done yet, of a "Delete forever" that is not over. */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM delete_item AS item " +
            "JOIN operation AS work ON work.id = item.operation_id " +
            "WHERE work.type = 'DELETE_FOREVER' AND work.state NOT IN ('DONE', 'FAILED') " +
            "AND item.done = 0 AND item.kind = :kind AND item.provider_id = :providerId)",
    )
    abstract suspend fun isBeingDeleted(
        kind: MessageKind,
        providerId: Long,
    ): Boolean
}
