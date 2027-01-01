package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.store.ContentPart
import com.itoolverse.sabsorted.data.store.ContentStore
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
        return StoredPart(place, type, null, content.size.toLong(), sha)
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

    override suspend fun parts(messageId: Long): StoreAnswer<List<ContentPart>> =
        StoreAnswer.Rows(parts[messageId].orEmpty())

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

class FakeUnsent : UnsentStates {
    var state = FileSendState.UNKNOWN

    override suspend fun of(
        message: com.itoolverse.sabsorted.data.model.StoredMessage,
        ownNumbers: OwnNumbers,
    ) = state
}
