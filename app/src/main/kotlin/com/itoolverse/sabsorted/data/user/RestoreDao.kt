package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Query

/** What is asked of user.db for restores. */
@Dao
abstract class RestoreDao {
    @Query("SELECT * FROM restore_state")
    abstract suspend fun all(): List<RestoreStateRow>
}
