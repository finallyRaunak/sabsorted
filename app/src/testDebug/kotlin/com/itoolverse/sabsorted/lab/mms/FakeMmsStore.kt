// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import com.itoolverse.sabsorted.lab.LabCrash

/** Android's message store, as much of it as the steps use. It outlives a "killed" process. */
internal class FakeMmsStore : MmsStore {
    class Message(
        val id: Long,
        val writeId: String,
    ) {
        var box = BOX_DRAFTS
        val parts = mutableListOf<MmsPart>()
        val addresses = mutableListOf<Pair<String, Int>>()
        var subject: String? = null
    }

    val notices = mutableListOf<StoredNotice>()
    val messages = mutableListOf<Message>()
    val writes = mutableListOf<String>()
    var rows = 0L
    var lookupFails = false
    var refuse = false
    var refused = ""
    var dropSender = false
    var damageParts = false
    var dropAddresses = false
    var dieAfterNoticeDelete = false

    fun clear() {
        notices.clear()
        messages.clear()
        writes.clear()
    }

    private fun write(name: String): Boolean {
        if (refuse || refused == name) return false
        writes += name
        return true
    }

    override fun notices(): List<StoredNotice>? = if (lookupFails) null else notices.toList()

    override fun insertNotice(
        notice: Notice,
        subId: Int,
        nowSeconds: Long,
    ): Long {
        if (!write("insert notice")) return 0
        val id = ++rows
        val sender = notice.from.takeUnless { dropSender }
        notices +=
            StoredNotice(
                id = id,
                transactionId = notice.transactionId,
                contentLocation = notice.contentLocation,
                sender = sender,
                subId = subId,
                expiresAt = notice.expiresAt(nowSeconds),
                size = notice.size,
                dateSeconds = nowSeconds,
            )
        return id
    }

    override fun addSender(
        noticeId: Long,
        sender: String,
    ) {
        notices.replaceAll { if (it.id == noticeId) it.copy(sender = sender) else it }
    }

    override fun markSeen(noticeId: Long) {
        write("seen")
    }

    override fun messages(writeId: String): List<StoredMessage>? =
        messages.filter { it.writeId == writeId }.map { StoredMessage(it.id, it.box) }

    override fun insertHidden(
        message: Retrieved,
        writeId: String,
        notice: StoredNotice,
    ): Long {
        if (!write("insert message")) return 0
        val id = ++rows
        messages += Message(id, writeId).also { it.subject = message.subject }
        return id
    }

    override fun addAddress(
        messageId: Long,
        type: Int,
        number: String,
    ): Boolean {
        if (!write("add address")) return false
        if (!dropAddresses) messages.single { it.id == messageId }.addresses += number to type
        return true
    }

    override fun addPart(
        messageId: Long,
        sequence: Int,
        part: MmsPart,
    ): Boolean {
        if (!write("add part")) return false
        val data = if (damageParts) part.data.copyOf(part.data.size - 1) else part.data
        messages.single { it.id == messageId }.parts += MmsPart(part.contentType, data, part.charset)
        return true
    }

    override fun holds(
        messageId: Long,
        message: Retrieved,
        sender: String?,
    ): Boolean {
        val stored = messages.singleOrNull { it.id == messageId } ?: return false
        return stored.subject == message.subject &&
            stored.addresses.toSet() == addressesOf(message, sender).toSet() &&
            stored.parts.size == message.parts.size &&
            stored.parts.zip(message.parts).all { (a, b) -> a.stored().contentEquals(b.stored()) }
    }

    override fun commit(
        messageId: Long,
        writeId: String,
    ): Boolean {
        if (!write("commit")) return false
        messages.single { it.id == messageId }.box = BOX_INBOX
        return true
    }

    override fun deleteHidden(
        messageId: Long,
        writeId: String,
    ) = messages.removeAll { it.id == messageId && it.writeId == writeId && it.box == BOX_DRAFTS }

    override fun deleteNotice(notice: StoredNotice): Boolean {
        if (!write("delete notice")) return false
        val gone = notices.removeAll { it.id == notice.id }
        if (dieAfterNoticeDelete) {
            dieAfterNoticeDelete = false
            throw LabCrash()
        }
        return gone
    }
}
