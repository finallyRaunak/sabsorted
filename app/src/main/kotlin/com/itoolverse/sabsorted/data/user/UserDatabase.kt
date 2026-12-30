package com.itoolverse.sabsorted.data.user

import androidx.room3.Database
import androidx.room3.RoomDatabase

/** Every change of a table raises this and comes with a migration that keeps every row. */
const val USER_VERSION = 1

@Database(
    entities = [
        MessageDecisionRow::class,
        ChatDecisionRow::class,
        SenderRuleRow::class,
        SenderCorrectionRow::class,
        SpamRuleRow::class,
        DbInfoRow::class,
    ],
    version = USER_VERSION,
)
abstract class UserDatabase : RoomDatabase() {
    abstract fun dao(): UserDao
}
