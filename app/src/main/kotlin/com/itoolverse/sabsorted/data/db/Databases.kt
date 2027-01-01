// How the two databases are opened. Neither ever drops a table by itself: without a migration, also to an
// older version, the first use throws and the file keeps what it holds.

package com.itoolverse.sabsorted.data.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.user.AddBackups
import com.itoolverse.sabsorted.data.user.AddOperations
import com.itoolverse.sabsorted.data.user.UserDatabase

/** One for every step from an earlier version of user.db. */
private val userMigrations: List<Migration> = listOf(AddOperations, AddBackups)

fun openDerived(
    path: String,
    driver: SQLiteDriver = GuardedDriver(BundledSQLiteDriver()),
): DerivedDatabase =
    Room
        .databaseBuilder<DerivedDatabase>(name = path)
        .setDriver(driver)
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        .build()

/** A rollback journal, so that a decision is on the disk when its transaction ends. */
fun openUser(
    path: String,
    driver: SQLiteDriver = GuardedDriver(BundledSQLiteDriver()),
): UserDatabase {
    val builder =
        Room
            .databaseBuilder<UserDatabase>(name = path)
            .setDriver(driver)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
    userMigrations.forEach { builder.addMigrations(it) }
    return builder.build()
}
