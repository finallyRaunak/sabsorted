// Writes what the app sends to the network's server, in the format Android's PduComposer writes.

package com.itoolverse.sabsorted.messaging.mms.pdu

/** An m-send-req. The server fills in who it is from. With a layout part, it comes first and names the whole. */
fun writeSendRequest(
    transactionId: String,
    to: List<String>,
    parts: List<OutgoingPart>,
    subject: String? = null,
): ByteArray =
    start(MessageType.SEND_REQUEST, transactionId)
        .apply {
            octets(Header.FROM, 1, INSERT_ADDRESS)
            to.forEach {
                octets(Header.TO)
                val address = "$it$PHONE_SUFFIX"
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
            octets(Header.CONTENT_TYPE)
            bodyType(parts)
            uintvar(parts.size)
            parts.forEach { part(it) }
        }.toByteArray()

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
