// Reads a notice and a retrieved message, in the format Android's PduParser reads.

package com.itoolverse.sabsorted.messaging.mms.pdu

/** Later than any real moment, and small enough that adding two cannot overflow. */
internal const val MAX_SECONDS = 1L shl 40

/**
 * The message type is read first, so that a report is never taken for a notice that cannot be read. No
 * exception gets out, whatever the bytes are. An Error does.
 */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote the bytes.
fun readMms(bytes: ByteArray): MmsRead =
    try {
        when (messageType(WspInput(bytes))) {
            MessageType.NOTIFICATION -> notification(WspInput(bytes))
            MessageType.RETRIEVED -> retrieved(WspInput(bytes))
            in MessageType.KNOWN -> MmsRead.Other
            else -> MmsRead.Unreadable
        }
    } catch (e: Exception) {
        MmsRead.Unreadable
    }

private fun messageType(input: WspInput): Int {
    while (!input.done) {
        when (input.header()) {
            null -> Unit
            Header.MESSAGE_TYPE -> return input.octet()
            else -> input.value()
        }
    }
    malformed()
}

/** The headers both kinds of message have. */
internal class Fields {
    var transactionId: String? = null
    var sender: String? = null
    var subject: String? = null

    /** False for a header that is none of these; its value is then still to be read. */
    fun read(
        header: Int,
        input: WspInput,
    ): Boolean {
        when (header) {
            Header.MESSAGE_TYPE -> {
                input.octet()
            }

            Header.TRANSACTION_ID -> {
                if (input.hasRepeat(transactionId)) transactionId = input.plainText().let { transactionId ?: it }
            }

            Header.FROM -> {
                if (input.hasRepeat(sender)) sender = input.optional { from() }.let { sender ?: it }
            }

            Header.SUBJECT -> {
                subject = input.optionalString { encodedString() } ?: subject
            }

            else -> {
                return false
            }
        }
        return true
    }
}

// Once a value is held, a second name of its header may be a stray octet: what begins like the next header
// is left for it, and only what may be a value is read.
private fun WspInput.hasRepeat(held: String?) = held == null || (!done && peek() < FIRST_HEADER)

// A text to its NUL, whatever it starts with. Kept one byte to a character, as Android keeps them, so that it
// goes back as it came.
private fun WspInput.plainText(): String? = String(text(), Charsets.ISO_8859_1).takeIf { it.isNotEmpty() }

/** A header the message can do without: null when its value cannot be decoded. */
internal fun <T> WspInput.optional(read: WspInput.() -> T): T? {
    val value = value()
    return readOrNull { value.read() }
}

internal fun <T> WspInput.optionalString(read: WspInput.() -> T): T? {
    val value = stringValue()
    return readOrNull { value.read() }
}

internal fun WspInput.address(): String? = encodedString().substringBefore("/TYPE=").ifEmpty { null }

// An address, or a token that asks the server to fill it in.
private fun WspInput.from(): String? {
    val value = slice(valueLength())
    return if (value.octet() == ADDRESS_PRESENT) value.address() else null
}

private fun WspInput.expiry(): Expiry? {
    val value = slice(valueLength())
    val kind = value.octet()
    val seconds = value.integer()
    val isKnown = (kind == EXPIRY_ABSOLUTE || kind == EXPIRY_RELATIVE) && seconds in 0..MAX_SECONDS
    return if (isKnown) Expiry(seconds, kind == EXPIRY_RELATIVE) else null
}

private const val FIRST_HEADER = 0x80
private const val FIRST_PRINTABLE = 0x20
private const val LAST_PRINTABLE = 0x7E
private val PRINTABLE = FIRST_PRINTABLE..LAST_PRINTABLE

/** The content location of a notice. The first one stands, unless only a later one may be fetched. */
private class Location {
    var value: String? = null

    /** Text that is no header follows its end: a zero stands inside it, and what is after would be lost. */
    var isCut = false

    fun read(input: WspInput) {
        if (!input.hasRepeat(value)) return
        val next = input.plainText()?.withoutStrayName() ?: return
        if (value == null || (!isFetchable(value) && isFetchable(next))) {
            value = next
            isCut =
                !input.done && input.peek() in PRINTABLE && !input.isAtTextHeader() && !input.isOnlySpaces()
        }
    }

    // The octet that names this header, left on its own before the real one, is read into the address.
    private fun String.withoutStrayName() =
        trimStart(Header.CONTENT_LOCATION.toChar()).takeIf { isFetchable(it) } ?: this
}

private fun notification(input: WspInput): MmsRead {
    val fields = Fields()
    val location = Location()
    var size: Long? = null
    var expiry: Expiry? = null
    // Damage after what a fetch needs costs nothing: it ends the headers, and what was read is kept.
    readOrNull {
        while (!input.done) {
            val header = input.header()
            if (header == null || fields.read(header, input)) continue
            when (header) {
                Header.CONTENT_LOCATION -> location.read(input)
                Header.MESSAGE_SIZE -> size = input.optional { longInteger() }?.takeIf { it >= 0 } ?: size
                Header.EXPIRY -> expiry = input.optional { expiry() } ?: expiry
                else -> input.value()
            }
        }
    }
    // Without these it can be neither fetched nor answered.
    return MmsRead.Notification(
        fields.transactionId ?: malformed(),
        location.value.takeUnless { location.isCut } ?: malformed(),
        fields.sender,
        fields.subject,
        size,
        expiry,
    )
}
