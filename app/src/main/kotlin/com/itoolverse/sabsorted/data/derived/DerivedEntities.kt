// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The tables of derived.db: what can be thrown away and made again from Android's store and user.db.

package com.itoolverse.sabsorted.data.derived

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Fts4
import androidx.room3.FtsOptions
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderCheck
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.SpamFinding

/**
 * One row for each message in Android's store. [ruleCategory] is null while it is not sorted. The columns from
 * [category] on are worked out from the others and the person's decisions, by one function.
 */
@Entity(
    tableName = "message",
    indices = [
        Index("kind", "provider_id", unique = true),
        Index("placement", "category", "list_date_ms"),
        Index("placement", "chat_key", "list_date_ms"),
        Index("placement", "list_date_ms"),
        Index("list_date_ms"),
        Index("fingerprint"),
        Index("sender_key"),
        Index("chat_key"),
        Index("rule_version", "list_date_ms"),
        Index("rules_seq"),
    ],
)
@Suppress("LongParameterList") // One value for each column.
class MessageRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "row_id") val rowId: Long,
    val kind: MessageKind,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    val fingerprint: String,
    @ColumnInfo(name = "exact_print") val exactPrint: String,
    val recipe: Int,
    @ColumnInfo(name = "chat_key") val chatKey: String,
    /** Of the parties the keys were made from, to tell that the id holds others now. Null when not recorded. */
    @ColumnInfo(name = "party_mark") val partyMark: Long?,
    /** Of a received message only. Null for one without a sender. */
    @ColumnInfo(name = "sender_key") val senderKey: String?,
    @ColumnInfo(name = "key_assumed") val keyAssumed: Boolean,
    @ColumnInfo(name = "date_ms") val dateMs: Long,
    @ColumnInfo(name = "list_date_ms") val listDateMs: Long,
    val box: MessageBox,
    @ColumnInfo(name = "is_read") val isRead: Boolean,
    @ColumnInfo(name = "sim_sub_id") val simSubId: Int?,
    @ColumnInfo(name = "thread_id") val threadId: Long?,
    @ColumnInfo(name = "sender_kind") val senderKind: SenderKind?,
    @ColumnInfo(name = "message_type") val messageType: MessageType?,
    @ColumnInfo(name = "sender_check") val senderCheck: SenderCheck?,
    @ColumnInfo(name = "brand_id") val brandId: String?,
    @ColumnInfo(name = "rule_category") val ruleCategory: Category?,
    @ColumnInfo(name = "rule_reason") val ruleReason: Reason?,
    @ColumnInfo(name = "rule_warnings") val ruleWarnings: String,
    /** What a pattern matched, also while trust or "Not spam" keeps the mark away. */
    @ColumnInfo(name = "scam_finding") val scamFinding: SpamFinding?,
    @ColumnInfo(name = "code_protected") val codeProtected: Boolean,
    @ColumnInfo(name = "code_alerted") val codeAlerted: Boolean,
    /** Ids of the person's word rules that catch this message, with a comma after each. */
    @ColumnInfo(name = "word_rule_ids") val wordRuleIds: String,
    /** The newest change of a word rule that sorting knew of. */
    @ColumnInfo(name = "rules_seq") val rulesSeq: Long,
    /**
     * Sender rules up to this change do not move the message to Spam: it was showing when it was sorted or
     * placed again (RULE-51).
     */
    @ColumnInfo(name = "held_seq") val heldSeq: Long,
    @ColumnInfo(name = "rule_version") val ruleVersion: Int,
    @ColumnInfo(name = "sorted_at") val sortedAt: Long?,
    val tags: String,
    val category: Category?,
    val reason: Reason?,
    val placement: MessagePlace,
    val warnings: String,
    /** Of a picture message, a digest of each of its fields and parts. */
    @ColumnInfo(name = "content_prints") val contentPrints: String? = null,
) {
    override fun toString() = "MessageRow($kind, $providerId)"
}

/** Exactly one of the three values is set. Amounts are whole paise. */
@Entity(tableName = "extracted_value", primaryKeys = ["row_id", "name", "position"])
@Suppress("LongParameterList") // One value for each column.
class ExtractedValueRow(
    @ColumnInfo(name = "row_id") val rowId: Long,
    val name: ValueName,
    val position: Int,
    @ColumnInfo(name = "text_value") val textValue: String? = null,
    @ColumnInfo(name = "number_value") val numberValue: Long? = null,
    @ColumnInfo(name = "time_ms") val timeMs: Long? = null,
    @ColumnInfo(name = "expires_at") val expiresAt: Long? = null,
)

/** Dates without a time are kept as `yyyy-mm-dd` in the text column, as they belong to no time zone. */
enum class ValueName {
    CODE,
    CODE_LABEL,
    CODE_EXPIRY_STATED,
    CODE_PURPOSE,
    AMOUNT,
    DIRECTION,
    PAYEE,
    ACCOUNT_DIGITS,
    BALANCE,
    AVAILABLE_LIMIT,
    TRANSACTION_DATE,
    TRANSACTION_DATE_STATED,
    DUE_DATE,
    DELIVERY_DATE,
    DELIVERY_TIME,
    DELIVERED,
    EVIDENCE_WORDS,
    EVIDENCE_BILL,
}

/** Its row number is the message's `row_id`. All text in it was prepared by our own code first. */
@Fts4(tokenizer = FtsOptions.TOKENIZER_SIMPLE)
@Entity(tableName = "search_index")
class SearchRow(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val body: String,
    val sender: String,
    val extra: String,
    /** The names of contacts, apart from the rest, so that they can be cleared without the message. */
    val name: String = "",
) {
    override fun toString() = "SearchRow($rowId)"
}

/** The contacts as they were when messages were last sorted, to find those that changed. */
@Entity(tableName = "known_contact", primaryKeys = ["sender_key", "name"])
class KnownContactRow(
    @ColumnInfo(name = "sender_key") val senderKey: String,
    val name: String,
)

@Entity(tableName = "sync_state")
class SyncStateRow(
    @PrimaryKey val key: SyncKey,
    val value: String,
)

enum class SyncKey {
    HIGHEST_SMS_ID,
    HIGHEST_MMS_ID,
    IMPORT_POSITION,
    IMPORT_TOTAL,
    IMPORT_FINISHED,
    APPLIED_CHANGE,

    /** Whether a SIM of another country was in the phone when rows were last placed. */
    ANY_ABROAD,
    GENERATION_ID,

    /** Rows were removed and the index is not yet cleaned of their words. */
    INDEX_CLEANUP_DUE,

    /** How many times rows have been made stale. */
    STALE_MARKS,

    /**
     * How many rows were written without the names of contacts, as these could not be read. Gone once their
     * senders are marked to be sorted again.
     */
    CONTACTS_MISSED,

    /** Contacts access was withdrawn: no name is kept, or written, until contacts are read again. */
    NAMES_FORGOTTEN,
}
