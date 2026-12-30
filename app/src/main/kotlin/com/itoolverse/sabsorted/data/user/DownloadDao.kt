package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update

/** Picture messages on their way. Every change of a state names the state it expects. */
@Dao
@Suppress("TooManyFunctions") // One for each thing done with these tables.
interface DownloadDao {
    @Query("SELECT * FROM mms_download WHERE provider_id = :providerId")
    suspend fun ofNotice(providerId: Long): DownloadRow?

    @Query("SELECT * FROM mms_download WHERE operation_id = :operationId")
    suspend fun ofOperation(operationId: Long): DownloadRow?

    @Query("SELECT * FROM mms_download ORDER BY operation_id")
    suspend fun all(): List<DownloadRow>

    @Query("SELECT * FROM operation WHERE id = :id")
    suspend fun operation(id: Long): OperationRow?

    @Insert
    suspend fun insertOperation(row: OperationRow)

    @Insert
    suspend fun insert(row: DownloadRow)

    @Query("UPDATE mms_download SET state = :to WHERE operation_id = :operationId AND state = :from")
    suspend fun move(
        operationId: Long,
        from: DownloadState,
        to: DownloadState,
    ): Int

    @Update
    suspend fun update(row: DownloadRow)

    @Update
    suspend fun updateOperation(row: OperationRow)

    @Query("DELETE FROM mms_download WHERE operation_id = :operationId")
    suspend fun delete(operationId: Long)

    @Query("DELETE FROM operation WHERE id = :operationId")
    suspend fun deleteOperation(operationId: Long)
}
