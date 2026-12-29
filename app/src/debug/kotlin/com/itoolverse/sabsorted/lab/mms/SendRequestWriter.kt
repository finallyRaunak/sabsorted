// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

private const val VERSION_1_2 = 0x92
private const val STATUS_RETRIEVED = 0x81
private const val MULTIPART_MIXED = 0xA3
private const val TEXT_PLAIN = 0x83
private const val IMAGE_PNG = 0xA0
private const val PARAMETER_CHARSET = 0x81
private const val UTF_8 = 0xEA
private const val CONTENT_LOCATION = 0x8E

private fun octetsOf(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

private fun WspOutput.part(
    type: ByteArray,
    name: String,
    data: ByteArray,
) {
    val headers =
        WspOutput().apply {
            valueLength(type.size)
            raw(type)
            octets(CONTENT_LOCATION)
            text(name)
        }
    val head = headers.toByteArray()
    uintvar(head.size)
    uintvar(data.size)
    raw(head)
    raw(data)
}

/** An m-notifyresp-ind saying "retrieved", or, when [deferred], an m-acknowledge-ind. */
fun writeAcknowledgement(
    transactionId: String,
    deferred: Boolean,
): ByteArray =
    WspOutput()
        .apply {
            val type = if (deferred) MessageType.ACKNOWLEDGE else MessageType.NOTIFY_RESPONSE
            octets(Header.MESSAGE_TYPE, type, Header.TRANSACTION_ID)
            text(transactionId)
            octets(Header.VERSION, VERSION_1_2)
            if (!deferred) octets(Header.STATUS, STATUS_RETRIEVED)
        }.toByteArray()

/** An m-send-req with one text and one PNG picture to each of [to]. The server fills in From. */
fun writeSendRequest(
    transactionId: String,
    to: List<String>,
    text: String,
    image: ByteArray,
): ByteArray =
    WspOutput()
        .apply {
            octets(Header.MESSAGE_TYPE, MessageType.SEND_REQ, Header.TRANSACTION_ID)
            text(transactionId)
            octets(Header.VERSION, VERSION_1_2, Header.FROM, 1, INSERT_ADDRESS)
            to.forEach {
                octets(Header.TO)
                text("$it/TYPE=PLMN")
            }
            octets(Header.CONTENT_TYPE, MULTIPART_MIXED)
            uintvar(2)
            part(octetsOf(TEXT_PLAIN, PARAMETER_CHARSET, UTF_8), "text.txt", text.toByteArray())
            part(octetsOf(IMAGE_PNG), "image.png", image)
        }.toByteArray()
