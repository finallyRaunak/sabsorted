// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

const val BOX_INBOX = 1
const val BOX_DRAFTS = 3

/** A notice row in Android's store. It prints ids only. */
data class StoredNotice(
    val id: Long,
    val transactionId: String,
    val contentLocation: String,
    val sender: String?,
    val subId: Int,
    val expiresAt: Long,
    val size: Long,
    val dateSeconds: Long,
) {
    override fun toString() = "StoredNotice(id=$id)"
}

/** The address rows of a message: who it is from, or the notice's sender, then To and Cc. */
internal fun addressesOf(
    message: Retrieved,
    sender: String?,
): List<Pair<String, Int>> =
    listOfNotNull((message.from ?: sender)?.let { it to ADDRESS_FROM }) +
        message.to.map { it to ADDRESS_TO } + message.cc.map { it to ADDRESS_CC }

/** A fetched message's row, and the box it is in. */
data class StoredMessage(
    val id: Long,
    val box: Int,
)

/**
 * What the steps of DATA-20 ask of Android's store. A write returns false, or 0, when it was
 * refused. A look-up returns null when it failed, which is not the same as finding nothing.
 */
@Suppress("TooManyFunctions")
interface MmsStore {
    fun notices(): List<StoredNotice>?

    fun insertNotice(
        notice: Notice,
        subId: Int,
        nowSeconds: Long,
    ): Long

    fun addSender(
        noticeId: Long,
        sender: String,
    )

    fun markSeen(noticeId: Long)

    /** The rows written with this id of ours. */
    fun messages(writeId: String): List<StoredMessage>?

    /** The first row of a message, in the hidden state. */
    fun insertHidden(
        message: Retrieved,
        writeId: String,
        notice: StoredNotice,
    ): Long

    fun addAddress(
        messageId: Long,
        type: Int,
        number: String,
    ): Boolean

    fun addPart(
        messageId: Long,
        sequence: Int,
        part: MmsPart,
    ): Boolean

    /** Whether every part of [message], and no other, reads back from the row byte for byte. */
    fun holds(
        messageId: Long,
        message: Retrieved,
        sender: String?,
    ): Boolean

    /** Moves the row out of the hidden state, in one write. */
    fun commit(
        messageId: Long,
        writeId: String,
    ): Boolean

    fun deleteHidden(
        messageId: Long,
        writeId: String,
    ): Boolean

    fun deleteNotice(notice: StoredNotice): Boolean
}
