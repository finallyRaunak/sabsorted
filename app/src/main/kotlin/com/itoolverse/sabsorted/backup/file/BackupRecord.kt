// The records of a backup file, as docs/data-model.md names them. None that holds a text, an address or a print
// is a data class: a generated toString would put it into logs.
@file:Suppress("LongParameterList") // One value for each field of a record.

package com.itoolverse.sabsorted.backup.file

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** An unknown value is left out of the file, and null here. Times are UTC milliseconds. */
sealed interface BackupRecord {
    @Serializable
    class Manifest(
        @SerialName("created_at") val createdAt: Long,
        @SerialName("app_version") val appVersion: String,
        @SerialName("rule_version") val ruleVersion: Int,
        val recipe: Int,
    ) : BackupRecord

    /** A record that stands for one message. [n] is its number in this file, from 1. */
    sealed interface OfMessage : BackupRecord {
        val n: Int
    }

    @Serializable
    class Sms(
        override val n: Int,
        val address: String? = null,
        val body: String = "",
        val date: Long,
        @SerialName("date_sent") val dateSent: Long? = null,
        val box: FileBox,
        val read: Boolean,
        @SerialName("sim_slot") val simSlot: Int? = null,
        @SerialName("sim_label") val simLabel: String? = null,
        @SerialName("send_state") val sendState: FileSendState? = null,
    ) : OfMessage {
        override fun toString() = "Sms($n)"
    }

    /** The three prints are of the whole message, and there only when something was left out of it. */
    @Serializable
    class Mms(
        override val n: Int,
        val addresses: List<FileParty> = emptyList(),
        val date: Long,
        @SerialName("date_sent") val dateSent: Long? = null,
        val box: FileBox,
        val read: Boolean,
        val subject: String? = null,
        val parts: List<FilePart> = emptyList(),
        @SerialName("sim_slot") val simSlot: Int? = null,
        @SerialName("sim_label") val simLabel: String? = null,
        @SerialName("send_state") val sendState: FileSendState? = null,
        @SerialName("more_left_out") val moreLeftOut: Int? = null,
        @SerialName("content_print") val contentPrint: String? = null,
        val fingerprint: String? = null,
        @SerialName("exact_print") val exactPrint: String? = null,
    ) : OfMessage {
        override fun toString() = "Mms($n)"
    }

    /** [bytes] of part [part] of message [n], at most 64 KiB, in the order of [chunk], from 0. */
    class Chunk(
        val n: Int,
        val part: Int,
        val chunk: Int,
        val bytes: ByteArray,
    ) : BackupRecord

    /** Names its message by [n], or, when that is not in the file, by kind, prints, date and count. */
    @Serializable
    class MessageNote(
        val n: Int? = null,
        val kind: String? = null,
        val fingerprint: String? = null,
        @SerialName("exact_print") val exactPrint: String? = null,
        val date: Long? = null,
        @SerialName("identical_count") val identicalCount: Int? = null,
        val country: String? = null,
        @SerialName("starred_at") val starredAt: Long? = null,
        @SerialName("archived_at") val archivedAt: Long? = null,
        @SerialName("bin_at") val binAt: Long? = null,
        @SerialName("corrected_category") val correctedCategory: String? = null,
        @SerialName("not_spam_at") val notSpamAt: Long? = null,
        @SerialName("marked_spam_at") val markedSpamAt: Long? = null,
        @SerialName("decided_at") val decidedAt: Long? = null,
        @SerialName("kept_at") val keptAt: Long? = null,
    ) : BackupRecord

    @Serializable
    class ChatNote(
        @SerialName("chat_key") val chatKey: String,
        @SerialName("pinned_at") val pinnedAt: Long? = null,
        @SerialName("muted_at") val mutedAt: Long? = null,
    ) : BackupRecord

    @Serializable
    class SenderNote(
        @SerialName("sender_key") val senderKey: String,
        val list: String,
        @SerialName("created_at") val createdAt: Long,
        @SerialName("removed_at") val removedAt: Long? = null,
    ) : BackupRecord

    @Serializable
    class CorrectionNote(
        @SerialName("sender_key") val senderKey: String,
        val category: String,
        @SerialName("created_at") val createdAt: Long,
        @SerialName("removed_at") val removedAt: Long? = null,
    ) : BackupRecord

    @Serializable
    class SpamNote(
        @SerialName("rule_type") val ruleType: String,
        val value: String,
        @SerialName("created_at") val createdAt: Long,
        @SerialName("removed_at") val removedAt: Long? = null,
    ) : BackupRecord

    /** [values] by the names of the settings file. What the phone keeps to itself is never among them. */
    @Serializable
    class Settings(
        val values: Map<String, String>,
    ) : BackupRecord {
        override fun toString() = "Settings(${values.size})"
    }

    /** [counts]: from each record type, its number as text, to how many came before. */
    @Serializable
    class End(
        val messages: Int,
        val counts: Map<String, Int>,
    ) : BackupRecord
}

@Serializable
enum class FileBox {
    @SerialName("inbox")
    INBOX,

    @SerialName("sent")
    SENT,

    @SerialName("failed")
    FAILED,
}

@Serializable
enum class FileSendState { UNKNOWN, FAILED }

@Serializable
class FileParty(
    /** from, to, cc or bcc. */
    val role: String,
    val address: String,
)

/** Content is in [text], or in chunks that add up to [size], or was left out. */
@Serializable
class FilePart(
    val index: Int,
    val type: String,
    val name: String? = null,
    val text: String? = null,
    val size: Long? = null,
    @SerialName("left_out") val leftOut: Boolean = false,
    val unreadable: Boolean = false,
)
