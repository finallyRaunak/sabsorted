// Every message on the phone, one at a time, as the records of a backup file. Used by a backup and by the XML
// export.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SimPlace
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.delay
import java.io.File
import java.io.InputStream
import java.util.UUID

private const val MOMENT_MS = 250L

/** The content of part [index] that is not in the record itself: [size] bytes, good only until `each` returns. */
class ContentBytes(
    val index: Int,
    val size: Long,
    private val source: () -> InputStream,
) {
    fun open(): InputStream = source()
}

/** [ref] and [matches] tell the message again, for the notes made on it. */
class ContentMessage(
    val record: BackupRecord.OfMessage,
    val parts: List<ContentBytes>,
    private val message: StoredMessage,
    private val ownNumbers: OwnNumbers,
) {
    val ref: MessageRef get() = message.ref
    val exactPrint: String get() = exactPrintOf(message, ownNumbers)

    /** Whether [print] is of this message, as it is now or as it was while a part could not be read. */
    fun matches(print: String) = isPrintOf(print, message, ownNumbers)

    override fun toString() = "ContentMessage(${record.n})"
}

sealed interface ContentEnd {
    /** Every message up to the ids noted first was handed on or is counted here. */
    class Done(
        val messages: Int,
        val leftOutParts: Int,
        val notDownloaded: Int,
        /** Picture messages the store never gave, and that the file is without. */
        val unreadable: Int = 0,
        /** SMS the file holds whole and a restore cannot put back, as their body is too long. */
        val tooLong: Int = 0,
    ) : ContentEnd

    data object NoAccess : ContentEnd

    /** The store gave no answer, or not the same one twice. Nothing tells what is missing. */
    data object StoreFailed : ContentEnd

    /** A part could not be set aside for want of room. */
    data object NoSpace : ContentEnd
}

/** How many messages a reading would hand on, and the ids it counted up to. */
class Counted(
    val messages: Int,
    val highest: HighestIds,
)

/**
 * The ids are noted first, pages are read by id, and the rows are counted again at the end: a message that the
 * store holds and did not hand on ends the reading. Those that arrive meanwhile wait for the next time.
 *
 * [spool] is a private folder where the bytes of one message's parts lie while it is handed on. So the size stated
 * for a part is the size of what follows, whatever the store does, and a part that breaks off is known before
 * anything of it is written. Each reading has a folder of its own in it, so that two at once keep their own, and
 * clears away what readings of a process that ended have left.
 */
class PhoneContent(
    private val store: MessageStore,
    private val content: ContentStore,
    private val unsent: UnsentStates,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val spool: File,
    /** The wait before a second look at a picture message whose parts are gone while it is there. */
    private val moment: suspend () -> Unit = { delay(MOMENT_MS) },
) {
    /** [upTo] as [count] gave it, so that what arrived since is left for the next time. */
    suspend fun messages(
        upTo: HighestIds? = null,
        each: suspend (ContentMessage) -> Unit,
    ): ContentEnd = reading(upTo, each)

    /** What a reading would hand on now, or null when the store does not say. Nothing is copied. */
    suspend fun count(): Counted? =
        (store.highestIds() as? StoreAnswer.Rows)?.value?.let { highest ->
            (reading(highest, null) as? ContentEnd.Done)?.let { Counted(it.messages, highest) }
        }

    private suspend fun reading(
        upTo: HighestIds?,
        each: (suspend (ContentMessage) -> Unit)?,
    ): ContentEnd {
        val own = File(spool, "run-${UUID.randomUUID()}").absoluteFile
        synchronized(inUse) {
            sweep()
            inUse += own
        }
        return try {
            ContentRead(store, content, unsent, ownNumbers(), own, upTo, each, moment).run()
        } catch (ended: ContentEnded) {
            ended.end
        } finally {
            own.deleteRecursively()
            synchronized(inUse) { inUse -= own }
        }
    }

    /** What a run that died left behind. */
    fun clear() {
        synchronized(inUse) { sweep() }
    }

    private fun sweep() {
        spool.absoluteFile
            .listFiles()
            .orEmpty()
            .filterNot { it in inUse }
            .forEach { it.deleteRecursively() }
    }

    private companion object {
        /** The folders of the readings of this process that run now. */
        val inUse = HashSet<File>()
    }
}

internal class ContentEnded(
    val end: ContentEnd,
) : RuntimeException()

/** A message and its record, before the number of the next one is known. */
internal class Prepared(
    val record: BackupRecord.OfMessage,
    val parts: List<ContentBytes> = emptyList(),
    val leftOut: Int = 0,
    /** It holds a body or a text that a restore cannot add. */
    val isTooLong: Boolean = false,
)

internal fun StoredMessage.simId(): Int? = subId?.takeIf { it >= 0 }

internal class SimPlaces(
    private val content: ContentStore,
) {
    private val known = mutableMapOf<Int, SimPlace?>()

    suspend fun of(message: StoredMessage): SimPlace? {
        val subId = message.simId() ?: return null
        if (subId !in known) known[subId] = content.sim(subId)
        return known[subId]
    }
}

internal val KINDS = listOf(MessageKind.SMS, MessageKind.MMS)
