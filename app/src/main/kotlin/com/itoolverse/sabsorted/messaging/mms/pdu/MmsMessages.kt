// What the reader of picture messages gives. Nothing here prints any of it.

package com.itoolverse.sabsorted.messaging.mms.pdu

/** When a waiting message is given up: a moment, or so long from the arrival of its notice. */
class Expiry(
    private val seconds: Long,
    private val isRelative: Boolean,
) {
    /** In seconds since 1970. */
    fun atSeconds(arrivedSeconds: Long): Long = if (isRelative) arrivedSeconds + seconds else seconds
}

/** One part of a message. */
@Suppress("LongParameterList") // What the format says of a part.
class MmsPart(
    val contentType: String,
    val data: ByteArray,
    val charset: Int? = null,
    val contentLocation: String? = null,
    val contentId: String? = null,
    val name: String? = null,
) {
    /** [data] read as text. */
    val text: String get() = decodeText(data, charset)

    override fun toString() = "MmsPart(${data.size} bytes)"
}

/** A part to send. [name] is also its content location and, between angle brackets, its content id. */
class OutgoingPart(
    val contentType: String,
    val name: String,
    val data: ByteArray,
) {
    override fun toString() = "OutgoingPart(${data.size} bytes)"
}

private val WEB_ADDRESS = Regex("https?://[^/?#\\s].*", RegexOption.IGNORE_CASE)

/**
 * Whether a content location may be asked for: it is an http or https address with something after the two
 * slashes. Which host it names is not looked at.
 */
fun isFetchable(contentLocation: String?): Boolean = contentLocation != null && WEB_ADDRESS.matches(contentLocation)

sealed interface MmsRead {
    /** The notice that a message waits at [contentLocation]. */
    @Suppress("LongParameterList") // What a notice says.
    class Notification(
        val transactionId: String,
        val contentLocation: String,
        val sender: String?,
        val subject: String?,
        val size: Long?,
        val expiry: Expiry?,
    ) : MmsRead {
        val mayBeFetched: Boolean get() = isFetchable(contentLocation)

        override fun toString() = "Notification(content hidden)"
    }

    /**
     * The message itself. [showsItsLength] is false for a body that is one part with no length of its own:
     * such a one cannot be told from the same one cut short.
     */
    @Suppress("LongParameterList") // What a message says.
    class Retrieved(
        val transactionId: String?,
        val sender: String?,
        val to: List<String>,
        val cc: List<String>,
        val subject: String?,
        val dateSeconds: Long?,
        val parts: List<MmsPart>,
        val showsItsLength: Boolean,
    ) : MmsRead {
        override fun toString() = "Retrieved(${parts.size} parts)"
    }

    /** The server's answer that it does not give the message, with its status. */
    class NotRetrieved(
        val status: Int,
        val transactionId: String?,
    ) : MmsRead {
        override fun toString() = "NotRetrieved($status)"
    }

    /** A delivery report or another message that is neither a notice nor a message. */
    data object Other : MmsRead

    data object Unreadable : MmsRead
}
