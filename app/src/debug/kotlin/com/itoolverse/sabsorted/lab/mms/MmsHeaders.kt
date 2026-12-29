// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Header names and message types of OMA-TS-MMS_ENC, with their top bit set as they are written.

package com.itoolverse.sabsorted.lab.mms

internal object Header {
    const val CC = 0x82
    const val CONTENT_LOCATION = 0x83
    const val CONTENT_TYPE = 0x84
    const val DATE = 0x85
    const val EXPIRY = 0x88
    const val FROM = 0x89
    const val MESSAGE_SIZE = 0x8E
    const val MESSAGE_TYPE = 0x8C
    const val VERSION = 0x8D
    const val STATUS = 0x95
    const val SUBJECT = 0x96
    const val REPLY_CHARGING_ID = 0x9E
    const val APPLIC_ID = 0xB7
    const val REPLY_APPLIC_ID = 0xB8
    const val AUX_APPLIC_ID = 0xB9
    const val TO = 0x97
    const val TRANSACTION_ID = 0x98
    const val RETRIEVE_STATUS = 0x99
}

internal object MessageType {
    const val SEND_REQ = 0x80
    const val NOTIFICATION = 0x82
    const val NOTIFY_RESPONSE = 0x83
    const val RETRIEVED = 0x84
    const val ACKNOWLEDGE = 0x85
}

/** Also the type numbers Android's store keeps: they are the octets above. */
const val ADDRESS_FROM = Header.FROM
const val ADDRESS_TO = Header.TO
const val ADDRESS_CC = Header.CC

private const val UTF8_CHARSET = 106
private const val ASCII_CHARSET = 3
private const val LATIN_CHARSET = 4
private const val UCS2_CHARSET = 1000
private const val UTF16_CHARSET = 1015
private const val LENGTH_START_MAX = 31

internal fun charsetFor(number: Int): java.nio.charset.Charset =
    when (number) {
        ASCII_CHARSET -> Charsets.US_ASCII
        LATIN_CHARSET -> Charsets.ISO_8859_1
        UCS2_CHARSET, UTF16_CHARSET -> Charsets.UTF_16
        else -> Charsets.UTF_8
    }

/**
 * A header the message can do without: null when its value cannot be decoded. A value that does
 * not end inside the bytes still fails them, since nothing after it can be placed.
 */
internal fun <T> WspInput.optional(read: WspInput.() -> T): T? {
    val value = value()
    return readOrNull { value.read() }
}

/** [optional] for a header whose value is a string. */
internal fun <T> WspInput.optionalString(read: WspInput.() -> T): T? {
    val value = stringValue()
    return readOrNull { value.read() }
}

/**
 * An Encoded-string-value: a text, or a length, a character set and a text. As Android's PduParser
 * does, a character set nobody here knows is kept, read as UTF-8, and inside a length the
 * closing NUL may be missing.
 */
internal fun WspInput.encodedString(): String {
    if (peek() > LENGTH_START_MAX) return String(text(), charsetFor(UTF8_CHARSET))
    val value = slice(valueLength())
    val charset = value.integer().toInt()
    return String(value.textToEnd(), charsetFor(charset))
}

/** An address without its type, such as "/TYPE=PLMN". An empty one is none. */
internal fun WspInput.address(): String? = encodedString().substringBefore("/TYPE=").ifEmpty { null }

/** The From value: an address, or a token asking the server to fill it in, which gives null. */
internal fun WspInput.from(): String? {
    val value = slice(valueLength())
    return when (value.octet()) {
        ADDRESS_PRESENT -> value.address()
        INSERT_ADDRESS -> null
        else -> unreadable()
    }
}

internal const val ADDRESS_PRESENT = 0x80
internal const val INSERT_ADDRESS = 0x81

/** Null when the bytes cannot be read, for whatever reason. */
internal fun <T> readOrNull(read: () -> T): T? =
    try {
        read()
    } catch (_: Unreadable) {
        null
    }
