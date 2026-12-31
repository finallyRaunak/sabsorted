// What the parts of receiving ask of each other. None of it opens a database.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.NewSms

/** A message that Android's store has not taken, as much of it as could be read. */
@Suppress("ArrayInDataClass") // Never compared.
sealed interface HeldMessage {
    val arrivedAtMs: Long

    class Sms(
        val sms: NewSms,
    ) : HeldMessage {
        override val arrivedAtMs get() = sms.arrivedAtMs
    }

    /**
     * The parts as they came, of a message that could not be read, or could not be read whole. [isCopy]: what
     * could be read was saved or held on its own, so these are never put in the store as a message.
     */
    class RawSms(
        val pdus: List<ByteArray>,
        val format: String?,
        val subId: Int?,
        override val arrivedAtMs: Long,
        val isCopy: Boolean = false,
    ) : HeldMessage

    /** The notice of a picture message, as it came. */
    class Notice(
        val bytes: ByteArray,
        val isReadable: Boolean,
        val subId: Int?,
        override val arrivedAtMs: Long,
    ) : HeldMessage
}

/** [isTried]: Android's store may have it already. [appVersion]: of the app that could not read it. */
class HeldFile(
    val id: String,
    val message: HeldMessage,
    val isTried: Boolean,
    val isAlerted: Boolean,
    val appVersion: Long,
    /** Android's store has taken it: it is never inserted again. */
    val isStored: Boolean = false,
)

/** Messages kept in files until Android's store takes them (DATA-19). Nothing here throws. */
interface HeldFiles {
    /** Its id, or null when neither a file nor the reserve could take it. */
    fun hold(message: HeldMessage): String?

    fun list(): List<HeldFile>

    /** False when what is held may be more than [list] gives: a place that holds some cannot be read. */
    fun isListWhole(): Boolean

    fun markTried(id: String): Boolean

    fun markStored(id: String): Boolean

    fun markAlerted(
        id: String,
        alerted: Boolean,
    ): Boolean

    fun delete(id: String): Boolean

    /** Keeps what came of a message whose row lacks a part. Never inserted; goes with the message. */
    fun keepBeside(
        ref: MessageRef,
        dateMs: Long,
        raw: HeldMessage,
    ): Boolean

    fun isPartMissing(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean

    /** Removes what [keepBeside] kept, when its message goes. True when nothing of it is left. */
    fun deleteBeside(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean
}

/** The time from which a missed alert counts (DATA-18). */
interface AlertFloor {
    /** Never raises it. */
    fun lowerTo(ms: Long)

    /** The first floor. Writes only where there is none. */
    fun startAt(ms: Long)

    fun now(): Long?

    /**
     * The quick check did not answer for the message that arrived at [arrivedAtMs], so its alert was not on the
     * codes channel, whatever it holds.
     */
    fun noteUnchecked(arrivedAtMs: Long)

    fun isUnchecked(arrivedAtMs: Long): Boolean
}

/** What follows once a message is safe and its alert posted. */
fun interface AfterReceive {
    /** Returns at once. [ref] is null for a held message. */
    fun run(ref: MessageRef?)
}

/** What sorting changes about an alert: a code found late, a mark, a move to Spam. */
fun interface AfterSorting {
    /** [refs] null: look for every message it may concern. */
    suspend fun run(refs: Collection<MessageRef>?)
}
