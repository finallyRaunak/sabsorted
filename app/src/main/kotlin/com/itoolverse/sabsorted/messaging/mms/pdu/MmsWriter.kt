// Writes what the app sends to the network's server, in the format Android's PduComposer writes.

package com.itoolverse.sabsorted.messaging.mms.pdu

private val PHONE_NUMBER = Regex("\\+?[0-9.\\-]+")
private const val BETWEEN_DIGITS = " \u00A0()"

/** How long the server keeps trying, as Android's own app asks: 7 days, in seconds. */
private const val KEEP_FOR_SECONDS = 7 * 24 * 60 * 60L

/**
 * An m-send-req. The server fills in who it is from. With a layout part, it comes first and names the whole.
 * [dateSeconds] is left out when null.
 */
fun writeSendRequest(
    transactionId: String,
    to: List<String>,
    parts: List<OutgoingPart>,
    subject: String? = null,
    dateSeconds: Long? = null,
): ByteArray =
    start(MessageType.SEND_REQUEST, transactionId)
        .apply {
            dateSeconds?.let {
                octets(Header.DATE)
                longInteger(it)
            }
            octets(Header.FROM, 1, INSERT_ADDRESS)
            to.forEach {
                octets(Header.TO)
                val address = addressOf(it)
                // A number is plain text. Anything else says which character set it is in.
                if (address.all { char -> char.code in ' '.code..'~'.code }) {
                    text(address.toByteArray())
                } else {
                    encodedString(address)
                }
            }
            subject?.takeIf { it.isNotEmpty() }?.let {
                octets(Header.SUBJECT)
                encodedString(it)
            }
            howToDeliver()
            octets(Header.CONTENT_TYPE)
            bodyType(parts)
            uintvar(parts.size)
            parts.forEach { part(it) }
        }.toByteArray()

// In the order and the encodings of PduComposer: what Android's own app says of every message it sends.
private fun WspOutput.howToDeliver() {
    octets(Header.MESSAGE_CLASS, CLASS_PERSONAL)
    octets(Header.EXPIRY)
    val expiry =
        WspOutput().apply {
            octets(EXPIRY_RELATIVE)
            longInteger(KEEP_FOR_SECONDS)
        }
    lengthAndValue(expiry.toByteArray())
    octets(Header.PRIORITY, PRIORITY_NORMAL)
    octets(Header.DELIVERY_REPORT, VALUE_NO)
    octets(Header.READ_REPORT, VALUE_NO)
}

// The suffix is for numbers alone, as PduComposer's rule has it. What people put between digits goes first.
private fun addressOf(recipient: String): String {
    // In "+91 (0) 555" the zero is for calls from inside the country.
    val written = if (recipient.trimStart().startsWith('+')) recipient.replace("(0)", "") else recipient
    val number = written.filterNot { it in BETWEEN_DIGITS }
    return if (PHONE_NUMBER.matches(number)) "$number$PHONE_SUFFIX" else recipient
}

/** An m-notifyresp-ind that says the message was retrieved. */
fun writeNotifyResponse(transactionId: String): ByteArray =
    start(MessageType.NOTIFY_RESPONSE, transactionId)
        .apply { octets(Header.STATUS, STATUS_RETRIEVED) }
        .toByteArray()

/** An m-acknowledge-ind, for a message fetched later. */
fun writeAcknowledgement(transactionId: String): ByteArray = start(MessageType.ACKNOWLEDGE, transactionId).toByteArray()

private fun start(
    type: Int,
    transactionId: String,
) = WspOutput().apply {
    octets(Header.MESSAGE_TYPE, type, Header.TRANSACTION_ID)
    plainText(transactionId)
    octets(Header.VERSION, VERSION_1_2)
}

private fun WspOutput.mediaType(name: String) {
    val number = CONTENT_TYPES.indexOf(name)
    if (number >= 0) shortInteger(number) else text(name.toByteArray())
}

private fun WspOutput.bodyType(parts: List<OutgoingPart>) {
    val layout = parts.firstOrNull()?.takeIf { it.contentType == SMIL_TYPE }
    if (layout == null) {
        mediaType(MIXED_TYPE)
        return
    }
    val value =
        WspOutput().apply {
            mediaType(RELATED_TYPE)
            shortInteger(Parameter.START)
            text("<${layout.name}>".toByteArray())
            shortInteger(Parameter.TYPE)
            text(SMIL_TYPE.toByteArray())
        }
    lengthAndValue(value.toByteArray())
}

private fun WspOutput.part(part: OutgoingPart) {
    val type =
        WspOutput().apply {
            mediaType(part.contentType)
            shortInteger(Parameter.NAME)
            text(part.name.toByteArray())
            if (part.contentType.startsWith("text/")) {
                shortInteger(Parameter.CHARSET)
                shortInteger(UTF_8_NUMBER)
            }
        }
    val headers =
        WspOutput()
            .apply {
                lengthAndValue(type.toByteArray())
                octets(PartHeader.CONTENT_ID)
                quotedString("<${part.name}>")
                octets(PartHeader.CONTENT_LOCATION)
                text(part.name.toByteArray())
            }.toByteArray()
    uintvar(headers.size)
    uintvar(part.data.size)
    raw(headers)
    raw(part.data)
}
