package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.store.ContentPart
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SimPlace
import com.itoolverse.sabsorted.data.store.StoreAnswer
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** The parts of the picture messages of a made-up phone, by message and place. */
class FakeContent : ContentStore {
    private val parts = mutableMapOf<Long, List<ContentPart>>()
    private val bytes = mutableMapOf<Long, ByteArray>()

    /** Parts that give this many bytes and then fail. */
    val breaks = mutableMapOf<Long, Int>()

    /** Told before a part is opened, to change it there. */
    var onOpen: (Long) -> Unit = {}

    /** Messages whose parts the store never gives. */
    val partsFail = mutableSetOf<Long>()

    /** Told before the parts of a message are listed. */
    var onParts: (Long) -> Unit = {}

    /** The picture messages that are only a notice. */
    var noticeIds = listOf<Long>()

    var sims = mapOf(1 to SimPlace(0, "Made-up SIM"))

    /** A file part of message [id] at [place] with [content], as the message store would show it. */
    fun filePart(
        id: Long,
        place: Int,
        content: ByteArray,
        type: String = "image/jpeg",
    ): StoredPart {
        put(id, place, content)
        val sha = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        return StoredPart(place, type, null, content.size.toLong(), sha, rowId(id, place))
    }

    fun put(
        id: Long,
        place: Int,
        content: ByteArray,
    ) {
        val rowId = rowId(id, place)
        bytes[rowId] = content
        val rows = parts[id].orEmpty().filterNot { it.id == rowId } + ContentPart(rowId, "file-$place", null)
        parts[id] = rows.sortedBy { it.id }
    }

    /** A part with no bytes of its own, such as a text. */
    fun plainPart(
        id: Long,
        place: Int,
    ) {
        put(id, place, ByteArray(0))
    }

    fun rowId(
        id: Long,
        place: Int,
    ) = id * 10_000 + place

    override suspend fun parts(messageId: Long): StoreAnswer<List<ContentPart>> {
        onParts(messageId)
        return if (messageId in partsFail) StoreAnswer.Failed else StoreAnswer.Rows(parts[messageId].orEmpty())
    }

    override suspend fun notices(): StoreAnswer<List<Long>> = StoreAnswer.Rows(noticeIds)

    /** The row of part [place] of message [id] gets another id, with the same name and no bytes under the old one. */
    fun renumber(
        id: Long,
        place: Int,
    ) {
        val old = rowId(id, place)
        val new = old + 5_000
        parts[id] = parts[id].orEmpty().map { if (it.id == old) ContentPart(new, it.name, null) else it }
        bytes.remove(old)?.let { bytes[new] = it }
    }

    /** As Android, which takes the bytes away with the rows. */
    fun removeParts(id: Long) {
        parts.remove(id)?.forEach { bytes.remove(it.id) }
    }

    override fun open(part: ContentPart): InputStream? {
        onOpen(part.id)
        val whole = bytes[part.id]?.let(::ByteArrayInputStream)
        val limit = breaks[part.id]
        return if (whole == null || limit == null) whole else breaking(whole, limit)
    }

    private fun breaking(
        whole: InputStream,
        limit: Int,
    ): InputStream =
        object : InputStream() {
            private var given = 0

            override fun read(): Int = if (given++ < limit) whole.read() else throw IOException("made-up break")

            override fun read(
                buffer: ByteArray,
                off: Int,
                len: Int,
            ): Int {
                if (given >= limit) throw IOException("made-up break")
                val count = whole.read(buffer, off, minOf(len, limit - given))
                given += count
                return count
            }
        }

    override suspend fun sim(subId: Int): SimPlace? = sims[subId]
}

/** A store that cannot give some messages, though it answers for the others. */
class BrokenStore(
    private val real: MessageStore,
) : MessageStore by real {
    /** Reading these fails. */
    val broken = mutableSetOf<MessageRef>()

    /** Reading these answers without them. */
    val omitted = mutableSetOf<MessageRef>()

    /** How many of the next looks at single messages answer with none. */
    var blankStubsAt = 0

    override suspend fun stubsAt(refs: Collection<MessageRef>): StoreAnswer<List<MessageStub>> {
        if (blankStubsAt > 0) {
            blankStubsAt--
            return StoreAnswer.Rows(emptyList())
        }
        return real.stubsAt(refs)
    }

    /** How often each was asked for. */
    val asked = mutableMapOf<MessageRef, Int>()

    override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> {
        refs.forEach { asked.merge(it, 1, Int::plus) }
        if (refs.any { it in broken }) return StoreAnswer.Failed
        return real.read(refs.filterNot { it in omitted })
    }
}

class FakeUnsent : UnsentStates {
    var state = FileSendState.UNKNOWN

    override suspend fun of(
        message: StoredMessage,
        ownNumbers: OwnNumbers,
    ) = state
}
