// Work that must not be half done: sends, drafts, downloads, backups, restores and removals (DATA-20 to DATA-31).
// In user.db, so that a rebuild of what can be made again never touches it.

package com.itoolverse.sabsorted.data.user

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.itoolverse.sabsorted.data.model.MessageKind

enum class OperationType { SEND, MMS_DOWNLOAD, DELETE_FOREVER, RESTORE, BACKUP }

enum class OperationState { WAITING, RUNNING, PAUSED, DONE, FAILED }

/**
 * [id] is random, not counted: a result that Android tells late must never fit work of a newer user.db.
 * [owner] names the process that runs it. [errorCode] is a fixed word, never what an error said.
 */
@Entity(tableName = "operation", indices = [Index("state", "type")])
@Suppress("LongParameterList") // One value for each column.
data class OperationRow(
    @PrimaryKey val id: Long,
    val type: OperationType,
    val state: OperationState,
    val owner: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val attempts: Int = 0,
    @ColumnInfo(name = "next_try_at") val nextTryAt: Long? = null,
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
)

enum class SendState { DRAFT, UNDO_WAIT, SENDING, SENT, DELIVERED, FAILED, UNKNOWN }

/**
 * One message on its way to one person, or one picture message to all of [recipient], which has a line for each.
 * [undoUntil] and [handedElapsed] are in time since boot, which counts only within the same [bootCount].
 */
@Entity(tableName = "send", indices = [Index("state"), Index("kind", "provider_id"), Index("operation_id")])
@Suppress("LongParameterList") // One value for each column.
data class SendRow(
    @PrimaryKey val id: Long,
    @ColumnInfo(name = "operation_id") val operationId: Long,
    @ColumnInfo(name = "chat_key") val chatKey: String,
    val recipient: String,
    val kind: MessageKind,
    @ColumnInfo(name = "provider_id") val providerId: Long? = null,
    val fingerprint: String,
    @ColumnInfo(name = "exact_print") val exactPrint: String,
    val body: String?,
    @ColumnInfo(name = "attachment_files") val attachmentFiles: String? = null,
    @ColumnInfo(name = "transaction_id") val transactionId: String? = null,
    @ColumnInfo(name = "message_date_ms") val messageDateMs: Long,
    @ColumnInfo(name = "sim_slot") val simSlot: Int?,
    @ColumnInfo(name = "sim_sub_id") val simSubId: Int?,
    val state: SendState,
    val attempt: Int = 1,
    @ColumnInfo(name = "part_count") val partCount: Int? = null,
    @ColumnInfo(name = "undo_until") val undoUntil: Long? = null,
    @ColumnInfo(name = "handed_at") val handedAt: Long? = null,
    @ColumnInfo(name = "handed_elapsed") val handedElapsed: Long? = null,
    @ColumnInfo(name = "boot_count") val bootCount: Int? = null,
    @ColumnInfo(name = "pdu_file") val pduFile: String? = null,
    /** Time awake since boot at the hand-over: Android's own wait for a picture message stops in sleep. */
    @ColumnInfo(name = "handed_uptime") val handedUptime: Long? = null,
    /** Time since boot when every part had its answer. */
    @ColumnInfo(name = "answered_elapsed") val answeredElapsed: Long? = null,
) {
    override fun toString() = "SendRow($id, $state)"
}

enum class DeliveryResult { DELIVERED, STILL_TRYING, NOT_DELIVERED }

/** Made before the hand-over, so that the number of parts is known. No [sentResult]: not answered yet. */
@Entity(tableName = "send_part", primaryKeys = ["send_id", "attempt", "part_index"])
data class SendPartRow(
    @ColumnInfo(name = "send_id") val sendId: Long,
    val attempt: Int,
    @ColumnInfo(name = "part_index") val partIndex: Int,
    @ColumnInfo(name = "sent_result") val sentResult: Int? = null,
    @ColumnInfo(name = "sent_error") val sentError: Int? = null,
    @ColumnInfo(name = "delivery_result") val deliveryResult: DeliveryResult? = null,
)

/** [recipients] has a line for each person, so that a chat with no message yet can be opened again. */
@Entity(tableName = "draft")
data class DraftRow(
    @PrimaryKey @ColumnInfo(name = "chat_key") val chatKey: String,
    val recipients: String,
    val body: String,
    @ColumnInfo(name = "attachment_files") val attachmentFiles: String? = null,
    @ColumnInfo(name = "sim_slot") val simSlot: Int? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    override fun toString() = "DraftRow(content hidden)"
}

enum class DownloadState {
    MMS_WAITING,
    MMS_DOWNLOADING,
    MMS_READY,
    MMS_FAILED,
    MMS_UNSAVED,
    MMS_EXPIRED,
    MMS_GONE,
}

enum class AckState { NOT_DUE, DUE, SENT, GIVEN_UP }

/**
 * [providerId] is the notice in Android's store, [newProviderId] the message written for it, found by [writeId].
 * [askedElapsed] is in time since boot, within [bootCount].
 */
@Entity(tableName = "mms_download", indices = [Index("provider_id", unique = true)])
@Suppress("LongParameterList") // One value for each column.
data class DownloadRow(
    @PrimaryKey @ColumnInfo(name = "operation_id") val operationId: Long,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "transaction_id") val transactionId: String,
    @ColumnInfo(name = "content_location") val contentLocation: String,
    @ColumnInfo(name = "sim_sub_id") val simSubId: Int?,
    @ColumnInfo(name = "write_id") val writeId: String? = null,
    val state: DownloadState,
    @ColumnInfo(name = "expires_at") val expiresAt: Long?,
    @ColumnInfo(name = "pdu_file") val pduFile: String? = null,
    @ColumnInfo(name = "is_reported") val isReported: Boolean = false,
    @ColumnInfo(name = "asked_elapsed") val askedElapsed: Long? = null,
    @ColumnInfo(name = "boot_count") val bootCount: Int? = null,
    @ColumnInfo(name = "new_provider_id") val newProviderId: Long? = null,
    @ColumnInfo(name = "code_alerted") val codeAlerted: Boolean = false,
    @ColumnInfo(name = "ack_state") val ackState: AckState = AckState.NOT_DUE,
) {
    override fun toString() = "DownloadRow($operationId, $state)"
}

/** The SIM the person last chose in a chat. */
@Entity(tableName = "chat_sim")
data class ChatSimRow(
    @PrimaryKey @ColumnInfo(name = "chat_key") val chatKey: String,
    @ColumnInfo(name = "sim_slot") val simSlot: Int,
    @ColumnInfo(name = "sim_sub_id") val simSubId: Int,
) {
    override fun toString() = "ChatSimRow($simSubId)"
}

/**
 * One message to remove for good. [binAt] is what its note said when the removal was asked for. [isStarted] is saved
 * before Android's store is asked to delete it, so that what is then missing is known to be this message.
 */
@Entity(tableName = "delete_item", primaryKeys = ["operation_id", "decision_id"])
@Suppress("LongParameterList") // One value for each column.
data class DeleteItemRow(
    @ColumnInfo(name = "operation_id") val operationId: Long,
    @ColumnInfo(name = "decision_id") val decisionId: Long,
    val kind: MessageKind,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "exact_print") val exactPrint: String,
    @ColumnInfo(name = "automatic") val isAutomatic: Boolean,
    @ColumnInfo(name = "bin_at") val binAt: Long?,
    @ColumnInfo(name = "started") val isStarted: Boolean = false,
    @ColumnInfo(name = "done") val isDone: Boolean = false,
) {
    override fun toString() = "DeleteItemRow($operationId, $decisionId)"
}

enum class RestoreSource { BACKUP, XML }

/** [headerHash] tells the file again. [writingTrId] is on the one picture message that may be half written. */
@Entity(tableName = "restore_state")
@Suppress("LongParameterList") // One value for each column.
class RestoreStateRow(
    @PrimaryKey @ColumnInfo(name = "operation_id") val operationId: Long,
    val source: RestoreSource,
    @ColumnInfo(name = "file_uri") val fileUri: String,
    @ColumnInfo(name = "header_hash") val headerHash: String,
    @ColumnInfo(name = "wrapped_key") val wrappedKey: ByteArray?,
    @ColumnInfo(name = "with_settings") val withSettings: Boolean,
    @ColumnInfo(name = "messages_only") val messagesOnly: Boolean,
    @ColumnInfo(name = "writing_record") val writingRecord: Int? = null,
    @ColumnInfo(name = "writing_tr_id") val writingTrId: String? = null,
    val added: Int = 0,
    val skipped: Int = 0,
    /** How many senders of the file it has put on the blocked list. */
    @ColumnInfo(name = "blocked_senders") val blockedSenders: Int = 0,
    /** Messages of the file the phone had before the first was added. Null until they are counted. */
    @ColumnInfo(name = "already_here") val alreadyHere: Int? = null,
) {
    override fun toString() = "RestoreStateRow($operationId)"
}

/** A backup this install made, or began to make: [verifiedAt] is null until it was read back and found whole. */
@Entity(tableName = "backup_file", indices = [Index("name", unique = true)])
@Suppress("LongParameterList") // One value for each column.
data class BackupFileRow(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val name: String,
    val uri: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "message_count") val messageCount: Int? = null,
    @ColumnInfo(name = "verified_at") val verifiedAt: Long? = null,
    @ColumnInfo(name = "needs_answer") val needsAnswer: Boolean = false,
    /** Whether it was made with a passphrase. */
    @ColumnInfo(name = "protected") val isProtected: Boolean,
    /** Its size when it was read back. */
    val bytes: Long? = null,
    /** SHA-256 of the whole file as it was read back, in hex. */
    val digest: String? = null,
    /** What this file is without. Null where that is not known. */
    @ColumnInfo(name = "left_out_parts") val leftOutParts: Int? = null,
    @ColumnInfo(name = "not_downloaded") val notDownloaded: Int? = null,
    @ColumnInfo(name = "not_saved") val notSaved: Int? = null,
    val unreadable: Int? = null,
    /** Messages in the file whose text is longer than a restore can put back. */
    @ColumnInfo(name = "too_long") val tooLong: Int? = null,
    /** Rules, list entries and chats beyond what a restore takes. */
    @ColumnInfo(name = "choices_left_out") val choicesLeftOut: Int? = null,
) {
    override fun toString() = "BackupFileRow($seq)"
}
