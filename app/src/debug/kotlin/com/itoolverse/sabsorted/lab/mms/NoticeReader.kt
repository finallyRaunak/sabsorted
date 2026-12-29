// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

private const val ABSOLUTE = 0x80
private const val RELATIVE = 0x81

/** The expiry of a notice: a moment, or so long from when it arrived. */
class Expiry(
    val seconds: Long = 0,
    val relative: Boolean = false,
)

/** An m-notification-ind, as far as the lab needs it. It prints nothing of it. */
class Notice(
    val transactionId: String,
    val contentLocation: String,
    val from: String?,
    val size: Long,
    private val expiry: Expiry,
) {
    /** In seconds since 1970, or 0 when the notice gave none. */
    fun expiresAt(nowSeconds: Long): Long = if (expiry.relative) nowSeconds + expiry.seconds else expiry.seconds

    override fun toString() = "Notice(size=$size)"
}

private class NoticeFields {
    var type = 0
    var transactionId = ""
    var contentLocation = ""
    var from: String? = null
    var size = 0L
    var expiry = Expiry()

    fun read(input: WspInput) {
        when (input.header()) {
            null -> {
                Unit
            }

            Header.MESSAGE_TYPE -> {
                type = input.octet()
            }

            Header.TRANSACTION_ID -> {
                transactionId = String(input.text())
            }

            Header.CONTENT_LOCATION -> {
                contentLocation = String(input.text())
            }

            Header.FROM -> {
                from = input.optional { from() }
            }

            Header.MESSAGE_SIZE -> {
                size = input.optional { longInteger() } ?: 0
            }

            Header.EXPIRY -> {
                input.optional { readExpiry(slice(valueLength())) }
            }

            // Strings the lab does not keep. A message class is not one: it may be a single
            // octet above ASCII, and its text form is a token, which skipValue reads.
            Header.SUBJECT, Header.REPLY_CHARGING_ID, Header.APPLIC_ID,
            Header.REPLY_APPLIC_ID, Header.AUX_APPLIC_ID,
            -> {
                input.stringValue()
            }

            else -> {
                input.skipValue()
            }
        }
    }

    private fun readExpiry(value: WspInput) {
        val kind = value.octet()
        if (kind != ABSOLUTE && kind != RELATIVE) unreadable()
        expiry = Expiry(value.integer(), kind == RELATIVE)
    }
}

/** Null when the bytes are not a notice that can be fetched. */
fun readNotice(bytes: ByteArray): Notice? =
    readOrNull {
        val input = WspInput(bytes)
        val fields = NoticeFields()
        while (!input.done) fields.read(input)
        fields.run {
            val usable = type == MessageType.NOTIFICATION && transactionId.isNotEmpty() && contentLocation.isNotEmpty()
            if (!usable) unreadable()
            Notice(transactionId, contentLocation, from, size, expiry)
        }
    }

/** A push that says what it is, and is not a notice of a message. */
internal fun isOtherPush(bytes: ByteArray): Boolean =
    bytes.size > 1 &&
        bytes[0] == Header.MESSAGE_TYPE.toByte() &&
        bytes[1] != MessageType.NOTIFICATION.toByte()
