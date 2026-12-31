// Reads back the send request this app wrote, which is what its row in the store is written from, and the status
// in the server's answer to it.

package com.itoolverse.sabsorted.messaging.mms.pdu

private const val SEND_CONFIRMATION = 0x81
private const val RESPONSE_STATUS = 0x92

/** An m-send-req of ours. */
class SendRequestRead(
    val to: List<String>,
    val parts: List<MmsPart>,
) {
    override fun toString() = "SendRequestRead(${parts.size} parts)"
}

/** Null when [bytes] are no send request that can be read to its end. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote the bytes.
fun readSendRequest(bytes: ByteArray): SendRequestRead? =
    try {
        val input = WspInput(bytes)
        val to = mutableListOf<String>()
        var parts: List<MmsPart>? = null
        var type = 0
        while (parts == null && !input.done) {
            when (input.header()) {
                null -> {}

                Header.MESSAGE_TYPE -> {
                    type = input.octet()
                }

                Header.TO -> {
                    input.optionalString { address() }?.let(to::add)
                }

                Header.CONTENT_TYPE -> {
                    input.contentType()
                    parts = input.parts()
                }

                else -> {
                    input.value()
                }
            }
        }
        parts?.takeIf { type == MessageType.SEND_REQUEST && to.isNotEmpty() }?.let { SendRequestRead(to, it) }
    } catch (e: Exception) {
        null
    }

/** The status of an m-send-conf, or null when there is none to read. */
@Suppress("TooGenericExceptionCaught", "SwallowedException", "ReturnCount") // As above; one for each header sought.
fun readSendStatus(bytes: ByteArray): Int? {
    try {
        val input = WspInput(bytes)
        var isConfirmation = false
        while (!input.done) {
            when (input.header()) {
                null -> Unit
                Header.MESSAGE_TYPE -> isConfirmation = input.octet() == SEND_CONFIRMATION
                RESPONSE_STATUS -> return input.octet().takeIf { isConfirmation }
                else -> input.value()
            }
        }
    } catch (e: Exception) {
        return null
    }
    return null
}
