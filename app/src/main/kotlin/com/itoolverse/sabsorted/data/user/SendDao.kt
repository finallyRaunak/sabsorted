package com.itoolverse.sabsorted.data.user

import androidx.room3.Dao
import androidx.room3.Query

/** Sends, their parts, drafts and the SIM of a chat. Every change of a state names the state it expects. */
@Dao
interface SendDao {
    @Query("SELECT * FROM send WHERE id = :id")
    suspend fun send(id: Long): SendRow?
}
