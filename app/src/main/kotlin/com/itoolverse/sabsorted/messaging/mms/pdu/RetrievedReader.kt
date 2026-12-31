// Reads a message as the server gives it: its headers, and then its body.

package com.itoolverse.sabsorted.messaging.mms.pdu

private class Body(
    val parts: List<MmsPart>,
    val showsItsLength: Boolean,
)

// What follows the content type. One that is not multipart is one part, to the end of the bytes.
private fun WspInput.body(): Body {
    val type = contentType()
    if (type.isMultipart) return Body(parts(), showsItsLength = true)
    val data = bytes()
    if (data.isEmpty()) malformed()
    return Body(listOf(MmsPart(type.name, data, type.charset, name = type.fileName)), showsItsLength = false)
}

/** More than any message is written with: one over, so that a message with more is told apart. */
private const val MAX_COLLECTED = 101

private class RetrievedFields {
    val common = Fields()
    val to = mutableListOf<String>()
    val cc = mutableListOf<String>()
    var date: Long? = null
    var status = RETRIEVE_OK
    var body: Body? = null

    fun read(
        header: Int,
        input: WspInput,
    ) {
        if (common.read(header, input)) return
        when (header) {
            Header.TO -> collect(input, to)
            Header.CC -> collect(input, cc)
            Header.DATE -> date = input.optional { longInteger() }?.takeIf { it in 1..MAX_SECONDS } ?: date
            Header.RETRIEVE_STATUS -> status = input.octet()
            Header.CONTENT_TYPE -> body = input.body()
            else -> input.value()
        }
    }

    // A file of a few megabytes can hold millions of them: past the limit they are only stepped over.
    private fun collect(
        input: WspInput,
        into: MutableList<String>,
    ) {
        if (to.size + cc.size < MAX_COLLECTED) {
            input.optionalString { address() }?.let(into::add)
        } else {
            input.stringValue()
        }
    }
}

internal fun retrieved(input: WspInput): MmsRead {
    val fields = RetrievedFields()
    // The content type is the last header: the body follows it. Damage ends the reading, and an answer or a
    // body read before it still counts.
    readOrNull {
        while (fields.body == null && !input.done) input.header()?.let { fields.read(it, input) }
    }
    if (fields.status != RETRIEVE_OK) return MmsRead.NotRetrieved(fields.status, fields.common.transactionId)
    val body = fields.body ?: malformed()
    return MmsRead.Retrieved(
        fields.common.transactionId,
        fields.common.sender,
        fields.to,
        fields.cc,
        fields.common.subject,
        fields.date,
        body.parts,
        body.showsItsLength,
    )
}
