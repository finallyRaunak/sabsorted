// One reading of the store by PhoneContent.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

private const val PAGE = 500

/** Whole messages held at a time. A picture message is read alone, as its texts may be large. */
private const val SMS_AT_ONCE = 100

internal fun <T> StoreAnswer<T>.value(): T =
    when (this) {
        is StoreAnswer.Rows -> value
        StoreAnswer.NoAccess -> throw ContentEnded(ContentEnd.NoAccess)
        StoreAnswer.Failed -> throw ContentEnded(ContentEnd.StoreFailed)
    }

@Suppress("LongParameterList") // What one reading reads with.
internal class ContentRead(
    private val store: MessageStore,
    content: ContentStore,
    private val unsent: UnsentStates,
    private val ownNumbers: OwnNumbers,
    private val spool: File,
    private val each: suspend (ContentMessage) -> Unit,
) {
    private val records = ContentRecords(content, unsent, ownNumbers, spool)
    private val seen = KINDS.associateWith { HashSet<Long>() }
    private var messages = 0
    private var leftOut = 0
    private var notDownloaded = 0

    suspend fun run(): ContentEnd {
        val highest = store.highestIds().value()
        KINDS.forEach { kind -> pages(kind, highest.of(kind)) { take(kind, it) } }
        KINDS.forEach { kind ->
            pages(kind, highest.of(kind)) { ids ->
                if (!seen.getValue(kind).containsAll(ids)) throw ContentEnded(ContentEnd.StoreFailed)
            }
        }
        return ContentEnd.Done(messages, leftOut, notDownloaded)
    }

    private fun HighestIds.of(kind: MessageKind) = if (kind == MessageKind.SMS) sms else mms

    // Each page starts after the last id read, never at a position, so that a removal moves nothing past us.
    private suspend fun pages(
        kind: MessageKind,
        highest: Long,
        page: suspend (List<Long>) -> Unit,
    ) {
        var after = Long.MIN_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            val ids =
                store
                    .stubs(kind, after, PAGE)
                    .value()
                    .map { it.ref.id }
                    .filter { it <= highest }
            if (ids.isEmpty()) return
            page(ids)
            after = ids.max()
        }
    }

    private suspend fun take(
        kind: MessageKind,
        ids: List<Long>,
    ) {
        ids.chunked(if (kind == MessageKind.SMS) SMS_AT_ONCE else 1).forEach { few ->
            val read = store.read(few.map { MessageRef(kind, it) }).value()
            read.sortedBy { it.ref.id }.forEach { message ->
                currentCoroutineContext().ensureActive()
                if (message.ref.id in few) handOn(message)
            }
        }
    }

    private suspend fun handOn(message: StoredMessage) {
        seen.getValue(message.ref.kind) += message.ref.id
        // A draft was never a message, and what is not downloaded yet holds nothing to keep.
        when {
            message.box == MessageBox.DRAFT -> {
                return
            }

            message.notice != null -> {
                notDownloaded++
            }

            else -> {
                val prepared = records.of(messages + 1, message)
                messages++
                leftOut += prepared.leftOut
                val print = exactPrintOf(message, ownNumbers)
                each(ContentMessage(prepared.record, message.ref, print, prepared.parts))
                // What was set aside for this message has served.
                spool.deleteRecursively()
            }
        }
    }
}
