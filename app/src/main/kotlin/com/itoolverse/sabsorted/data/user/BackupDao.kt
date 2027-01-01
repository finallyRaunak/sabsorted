package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Query

/** What is asked of user.db for backups. */
@Dao
abstract class BackupDao {
    @Query("SELECT * FROM backup_file")
    abstract suspend fun all(): List<BackupFileRow>
}
