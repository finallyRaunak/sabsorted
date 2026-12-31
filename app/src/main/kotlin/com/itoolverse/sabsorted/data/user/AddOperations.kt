// The step of user.db from version 1 to 2.

package com.itoolverse.sabsorted.data.user

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Adds the tables for sends, drafts and downloads. What is there is not touched. */
internal object AddOperations : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) = TABLES.forEach { connection.execSQL(it) }
}

// As Room writes them for version 2: app/schemas holds the same.
private val TABLES =
    listOf(
        """
        CREATE TABLE IF NOT EXISTS `operation` (
            `id` INTEGER NOT NULL, `type` TEXT NOT NULL, `state` TEXT NOT NULL, `owner` TEXT, `created_at`
            INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, `attempts` INTEGER NOT NULL, `next_try_at`
            INTEGER, `error_code` TEXT, PRIMARY KEY(`id`)
        )
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS `index_operation_state_type` ON `operation` (`state`, `type`)
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `send` (
            `id` INTEGER NOT NULL, `operation_id` INTEGER NOT NULL, `chat_key` TEXT NOT NULL, `recipient`
            TEXT NOT NULL, `kind` TEXT NOT NULL, `provider_id` INTEGER, `fingerprint` TEXT NOT NULL,
            `exact_print` TEXT NOT NULL, `body` TEXT, `attachment_files` TEXT, `transaction_id` TEXT,
            `message_date_ms` INTEGER NOT NULL, `sim_slot` INTEGER, `sim_sub_id` INTEGER, `state` TEXT NOT
            NULL, `attempt` INTEGER NOT NULL, `part_count` INTEGER, `undo_until` INTEGER, `handed_at`
            INTEGER, `handed_elapsed` INTEGER, `boot_count` INTEGER, `pdu_file` TEXT, `handed_uptime`
            INTEGER, `answered_elapsed` INTEGER, PRIMARY KEY(`id`)
        )
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS `index_send_state` ON `send` (`state`)
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS `index_send_kind_provider_id` ON `send` (`kind`, `provider_id`)
        """.trimIndent(),
        """
        CREATE INDEX IF NOT EXISTS `index_send_operation_id` ON `send` (`operation_id`)
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `send_part` (
            `send_id` INTEGER NOT NULL, `attempt` INTEGER NOT NULL, `part_index` INTEGER NOT NULL,
            `sent_result` INTEGER, `sent_error` INTEGER, `delivery_result` TEXT, PRIMARY KEY(`send_id`,
            `attempt`, `part_index`)
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `draft` (
            `chat_key` TEXT NOT NULL, `recipients` TEXT NOT NULL, `body` TEXT NOT NULL, `attachment_files`
            TEXT, `sim_slot` INTEGER, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`chat_key`)
        )
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `mms_download` (
            `operation_id` INTEGER NOT NULL, `provider_id` INTEGER NOT NULL, `transaction_id` TEXT NOT NULL,
            `content_location` TEXT NOT NULL, `sim_sub_id` INTEGER, `write_id` TEXT, `state` TEXT NOT NULL,
            `expires_at` INTEGER, `pdu_file` TEXT, `is_reported` INTEGER NOT NULL, `asked_elapsed` INTEGER,
            `boot_count` INTEGER, `new_provider_id` INTEGER, `code_alerted` INTEGER NOT NULL, `ack_state`
            TEXT NOT NULL, PRIMARY KEY(`operation_id`)
        )
        """.trimIndent(),
        """
        CREATE UNIQUE INDEX IF NOT EXISTS `index_mms_download_provider_id` ON `mms_download` (`provider_id`)
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `chat_sim` (
            `chat_key` TEXT NOT NULL, `sim_slot` INTEGER NOT NULL, `sim_sub_id` INTEGER NOT NULL, PRIMARY
            KEY(`chat_key`)
        )
        """.trimIndent(),
    )
