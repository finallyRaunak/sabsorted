// Made-up retrieved messages, in the bytes the reader takes.

package com.itoolverse.sabsorted.messaging.mms

import java.io.ByteArrayOutputStream

internal const val PLAIN = "text/plain"
internal const val JPEG = "image/jpeg"

/** Not found, for good, as a retrieve status. */
internal const val GONE_STATUS = 0xE2

private fun ByteArrayOutputStream.octets(vararg values: Int) = values.forEach { write(it) }

private fun ByteArrayOutputStream.string(text: String) {
    write(text.toByteArray())
    write(0)
}

private fun ByteArrayOutputStream.uintvar(value: Int) {
    if (value >= 0x80) uintvarHigh(value shr 7)
    write(value and 0x7F)
}

private fun ByteArrayOutputStream.uintvarHigh(value: Int) {
    if (value >= 0x80) uintvarHigh(value shr 7)
    write((value and 0x7F) or 0x80)
}

private fun ByteArrayOutputStream.headers(
    from: String?,
    to: List<String>,
    status: Int?,
    subject: String? = null,
) {
    octets(0x8C, 0x84, 0x98)
    string("T-server")
    octets(0x8D, 0x92, 0x85, 4, 0x65, 0x00, 0x00, 0x00)
    if (from != null) {
        val address = "$from/TYPE=PLMN"
        octets(0x89, address.length + 2, 0x80)
        string(address)
    }
    to.forEach {
        octets(0x97)
        string("$it/TYPE=PLMN")
    }
    if (subject != null) {
        octets(0x96)
        string(subject)
    }
    if (status != null) octets(0x99, status)
}

/** A whole multipart message, each part a content type and its bytes. */
internal fun retrievedMessage(
    vararg parts: Pair<String, ByteArray>,
    from: String? = LAB_SENDER,
    to: List<String> = listOf("+915550000009"),
    subject: String? = null,
): ByteArray =
    ByteArrayOutputStream()
        .apply {
            headers(from, to, status = null, subject)
            // Mixed multipart.
            octets(0x84, 0xA3)
            uintvar(parts.size)
            parts.forEach { (type, data) ->
                val head = ByteArrayOutputStream().apply { string(type) }.toByteArray()
                uintvar(head.size)
                uintvar(data.size)
                write(head)
                write(data)
            }
        }.toByteArray()

/** As [retrievedMessage], each part with a content location too. */
internal fun namedMessage(vararg parts: Triple<String, String, ByteArray>): ByteArray =
    ByteArrayOutputStream()
        .apply {
            headers(LAB_SENDER, listOf("+915550000009"), status = null)
            octets(0x84, 0xA3)
            uintvar(parts.size)
            parts.forEach { (type, location, data) ->
                val head =
                    ByteArrayOutputStream()
                        .apply {
                            string(type)
                            // Content-Location.
                            octets(0x8E)
                            string(location)
                        }.toByteArray()
                uintvar(head.size)
                uintvar(data.size)
                write(head)
                write(data)
            }
        }.toByteArray()

internal fun textMessage(text: String) = retrievedMessage(PLAIN to text.toByteArray())

/** A body that is one part with no length of its own, so that it cannot show that it was cut. */
internal fun singlePartMessage(text: String): ByteArray =
    ByteArrayOutputStream()
        .apply {
            headers(LAB_SENDER, emptyList(), status = null)
            // text/plain.
            octets(0x84, 0x83)
            write(text.toByteArray())
        }.toByteArray()

/** The server's answer that it does not give the message. */
internal fun refusal(status: Int = GONE_STATUS): ByteArray =
    ByteArrayOutputStream().apply { headers(null, emptyList(), status) }.toByteArray()
