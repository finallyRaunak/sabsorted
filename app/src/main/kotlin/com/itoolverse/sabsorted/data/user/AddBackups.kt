// The step of user.db from version 2 to 3.

package com.itoolverse.sabsorted.data.user

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Adds the tables for removals, restores and backups. What is there is not touched. */
@Suppress("MagicNumber") // The two versions.
internal object AddBackups : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) = TABLES.forEach { connection.execSQL(it) }
}

// As Room writes them for version 3: app/schemas holds the same.
private val TABLES =
    listOf(
        """
        CREATE TABLE IF NOT EXISTS `delete_item` (
            `operation_id` INTEGER NOT NULL, `decision_id` INTEGER NOT NULL, `kind` TEXT NOT NULL,
            `provider_id` INTEGER NOT NULL, `exact_print` TEXT NOT NULL, `automatic` INTEGER NOT NULL,
            `bin_at` INTEGER, `started` INTEGER NOT NULL, `done` INTEGER NOT NULL,
            PRIMARY KEY(`operation_id`, `decision_id`)
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `restore_state` (
            `operation_id` INTEGER NOT NULL, `source` TEXT NOT NULL, `file_uri` TEXT NOT NULL,
            `header_hash` TEXT NOT NULL, `wrapped_key` BLOB, `with_settings` INTEGER NOT NULL,
            `messages_only` INTEGER NOT NULL, `writing_record` INTEGER, `writing_tr_id` TEXT,
            `added` INTEGER NOT NULL, `skipped` INTEGER NOT NULL, `blocked_senders` INTEGER NOT NULL,
            `already_here` INTEGER, PRIMARY KEY(`operation_id`)
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `backup_file` (
            `seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `uri` TEXT,
            `created_at` INTEGER NOT NULL, `message_count` INTEGER, `verified_at` INTEGER,
            `needs_answer` INTEGER NOT NULL, `protected` INTEGER NOT NULL,
            `bytes` INTEGER, `digest` TEXT, `left_out_parts` INTEGER, `not_downloaded` INTEGER,
            `not_saved` INTEGER, `unreadable` INTEGER, `too_long` INTEGER, `choices_left_out` INTEGER
        )
        """.trimIndent(),
        """
        CREATE UNIQUE INDEX IF NOT EXISTS `index_backup_file_name` ON `backup_file` (`name`)
        """.trimIndent(),
    )
