// A message as Android's store holds it. No class here that holds text or an address is a data class:
// a generated toString would put it into logs.

package com.itoolverse.sabsorted.data.model

/** SMS and MMS are separate tables with separate numbers. */
enum class MessageKind { SMS, MMS }

/** Android's number for a message. It can be used again after a delete, so it never proves identity alone. */
data class MessageRef(
    val kind: MessageKind,
    val id: Long,
)

/** [UNKNOWN] is a box number this app does not know. It counts as received, so that it is shown. */
enum class MessageBox { INBOX, SENT, DRAFT, OUTBOX, FAILED, QUEUED, UNKNOWN }

val MessageBox.isIncoming: Boolean get() = this == MessageBox.INBOX || this == MessageBox.UNKNOWN

enum class PartyRole { FROM, TO, CC, BCC }

/** [address] is exactly as stored. */
class Party(
    val role: PartyRole,
    val address: String,
)

/**
 * [index] is the part's place in the message, 0, 1, 2 and so on, each used once, in the order of the store's
 * own sequence number and then of its row id. [text] is set for a text part. [sha256] is null when the bytes
 * could not be read.
 */
@Suppress("LongParameterList") // One value for each column of a part.
class StoredPart(
    val index: Int,
    val contentType: String,
    val text: String?,
    val byteLength: Long,
    val sha256: String?,
    /** The store's own number of the part, null where a message was not read from the store. */
    val rowId: Long? = null,
)

/** What a picture message that is not downloaded yet has in place of content. */
class PictureNotice(
    val transactionId: String?,
    val contentLocation: String?,
    val size: Long?,
)

/**
 * [dateMs] is Android's `date`, of a picture message in whole seconds times 1000. [dateSentMs] is null when
 * the network gave none. An SMS has one party: its sender ([PartyRole.FROM]) or its recipient, or none.
 */
@Suppress("LongParameterList") // One value for each thing the store says about a message.
class StoredMessage(
    val ref: MessageRef,
    val box: MessageBox,
    val parties: List<Party>,
    val body: String,
    val dateMs: Long,
    val dateSentMs: Long?,
    val isRead: Boolean,
    val subId: Int?,
    val threadId: Long?,
    val subject: String? = null,
    val parts: List<StoredPart> = emptyList(),
    val notice: PictureNotice? = null,
) {
    /** The address a received message came from, null when it has none. */
    val sender: String? get() = parties.firstOrNull { it.role == PartyRole.FROM }?.address

    override fun toString() = "StoredMessage(${ref.kind}, ${ref.id})"
}

/** The columns a light pass compares. */
data class MessageStub(
    val ref: MessageRef,
    val dateMs: Long,
    val box: MessageBox,
    val isRead: Boolean,
    /** Null when the store gives none. */
    val threadId: Long? = null,
    /** [partyMarkOf] an SMS. Null where it is not told, as of a picture message, whose addresses are apart. */
    val partyMark: Long? = null,
    /** Null when the network gave none, and where it was not asked for. */
    val dateSentMs: Long? = null,
) {
    // A mark can be tried against guessed numbers, so it is not shown.
    override fun toString() = "MessageStub(${ref.kind}, ${ref.id})"
}
