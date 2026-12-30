package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Query

/** Picture messages on their way. Every change of a state names the state it expects. */
@Dao
interface DownloadDao {
    @Query("SELECT * FROM mms_download WHERE provider_id = :providerId")
    suspend fun ofNotice(providerId: Long): DownloadRow?
}
