package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Query

/** What is asked of user.db for removals. */
@Dao
abstract class RemovalDao {
    @Query("SELECT * FROM delete_item")
    abstract suspend fun all(): List<DeleteItemRow>
}
