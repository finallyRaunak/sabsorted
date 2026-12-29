// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

private const val RETRIEVE_OK = 0x80
private const val HIGH_BIT = 0x80
private const val SHORT_LENGTH_MAX = 30
private const val LENGTH_QUOTE = 31
private const val PARAMETER_CHARSET = 1L
private const val PART_CONTENT_LOCATION = 0x8E
private const val PART_CONTENT_ID = 0xC0
private const val UNKNOWN_TYPE = "application/octet-stream"

/** A part takes at least this many octets: two lengths and a content type. */
private const val SMALLEST_PART = 3

@Suppress("MagicNumber") // The numbers are the table itself.
private val CONTENT_TYPES =
    mapOf(
        0x02L to "text/html",
        0x03L to "text/plain",
        0x07L to "text/x-vCard",
        0x0BL to "multipart/*",
        0x0CL to "multipart/mixed",
        0x0FL to "multipart/alternative",
        0x1DL to "image/gif",
        0x1EL to "image/jpeg",
        0x20L to "image/png",
        0x23L to "application/vnd.wap.multipart.mixed",
        0x26L to "application/vnd.wap.multipart.alternative",
        0x33L to "application/vnd.wap.multipart.related",
    )

/** The types whose text Android's store keeps in a column, not in a file. */
private val TEXT_TYPES = setOf("text/plain", "application/smil")

/** One part of a message. It prints nothing of it. */
class MmsPart(
    val contentType: String,
    val data: ByteArray,
    val charset: Int = 0,
    val location: String? = null,
    val contentId: String? = null,
) {
    val isText get() = contentType in TEXT_TYPES

    /** The bytes to compare with what the store gives back: a text as UTF-8. */
    fun stored(): ByteArray = if (isText) text().toByteArray() else data

    fun text(): String = String(data, charsetFor(charset))

    override fun toString() = "MmsPart(${data.size} bytes)"
}

/** An m-retrieve-conf. It exists only for one read to its very end. */
@Suppress("LongParameterList")
class Retrieved(
    val from: String?,
    val to: List<String>,
    val cc: List<String>,
    val dateSeconds: Long,
    val parts: List<MmsPart>,
    val subject: String? = null,
    val transactionId: String? = null,
) {
    override fun toString() = "Retrieved(parts=${parts.size})"
}

private class ContentType(
    val name: String,
    val charset: Int,
)

private fun WspInput.mediaType(): String =
    if (peek() >= HIGH_BIT || peek() <= SHORT_LENGTH_MAX) {
        CONTENT_TYPES[integer()] ?: UNKNOWN_TYPE
    } else {
        String(text())
    }

private fun WspInput.contentType(): ContentType {
    if (peek() > LENGTH_QUOTE) return ContentType(mediaType(), 0)
    val value = slice(valueLength())
    val name = value.mediaType()
    var charset = 0
    while (!value.done) {
        // A parameter is named by a number, or else in text.
        if (value.peek() >= HIGH_BIT || value.peek() <= SHORT_LENGTH_MAX) {
            val token = value.integer()
            val numeric = !value.done && (value.peek() >= HIGH_BIT || value.peek() <= SHORT_LENGTH_MAX)
            if (token == PARAMETER_CHARSET && numeric) charset = value.integer().toInt() else value.skipValue()
        } else {
            value.text()
            value.skipValue()
        }
    }
    return ContentType(name, charset)
}

private fun WspInput.part(): MmsPart {
    val headersLength = uintvar()
    val dataLength = uintvar()
    val headers = slice(headersLength)
    val data = take(dataLength)
    val type = headers.contentType()
    var location: String? = null
    var contentId: String? = null
    while (!headers.done) {
        when (headers.header()) {
            null -> Unit

            PART_CONTENT_LOCATION -> location = String(headers.text())

            // Written as a quoted string, which opens with a quotation mark.
            PART_CONTENT_ID -> contentId = String(headers.text()).removePrefix("\"")

            else -> headers.skipValue()
        }
    }
    return MmsPart(type.name, data, type.charset, location, contentId)
}

/**
 * Only a multipart body says where it ends, so no other body is read: a file cut short could
 * not be told from a whole one.
 */
private fun WspInput.parts(): List<MmsPart> {
    val type = contentType().name
    if (!type.startsWith("multipart/") && !type.startsWith("application/vnd.wap.multipart.")) unreadable()
    val count = uintvar()
    // A count beyond what is left is a lie, and is refused before a list is made for it.
    if (count < 1 || count > left / SMALLEST_PART) unreadable()
    val parts = List(count.toInt()) { part() }
    if (!done) unreadable()
    return parts
}

private class RetrievedFields {
    var type = 0
    var from: String? = null
    var date = 0L
    var subject: String? = null
    var transactionId: String? = null
    val to = mutableListOf<String>()
    val cc = mutableListOf<String>()
    var parts: List<MmsPart>? = null

    fun read(input: WspInput) {
        when (input.header()) {
            null -> Unit

            Header.MESSAGE_TYPE -> type = input.octet()

            Header.FROM -> from = input.optional { from() }

            Header.SUBJECT -> subject = input.optionalString { encodedString() }

            Header.TRANSACTION_ID -> transactionId = input.optionalString { String(text()) }

            Header.DATE -> date = input.optional { longInteger() } ?: 0

            Header.TO -> input.optionalString { address() }?.let(to::add)

            Header.CC -> input.optionalString { address() }?.let(cc::add)

            Header.RETRIEVE_STATUS -> if (input.octet() != RETRIEVE_OK) unreadable()

            // The last header: the body follows it.
            Header.CONTENT_TYPE -> parts = input.parts()

            else -> input.skipValue()
        }
    }
}

/** Null when the bytes are not a whole message. */
fun readRetrieved(bytes: ByteArray): Retrieved? =
    readOrNull {
        val input = WspInput(bytes)
        val fields = RetrievedFields()
        while (!input.done) fields.read(input)
        val parts = fields.parts
        if (fields.type != MessageType.RETRIEVED || parts == null) unreadable()
        Retrieved(fields.from, fields.to, fields.cc, fields.date, parts, fields.subject, fields.transactionId)
    }
