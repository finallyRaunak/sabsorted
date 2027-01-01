package com.itoolverse.sabsorted.backup.file

import java.util.TreeMap

private const val MAX_PART_INDEX = 0xFFFF

/**
 * What the messages of a file must keep to. Their numbers start at 1 and only rise, or a decision could go to the
 * wrong one. And the bytes a picture message still has to get: chunks follow their message with nothing between,
 * in part order and then chunk order, and add up to exactly the size each part states. Writer and reader hold to
 * the same.
 */
internal class PartsDue {
    /** The number of the latest message. */
    private var n = 0
    private val owed = TreeMap<Int, Long>()
    private var nextChunk = 0

    val isDue: Boolean get() = owed.isNotEmpty()

    fun start(message: BackupRecord.OfMessage) {
        end()
        if (message.n <= n) broken()
        n = message.n
        if (message is BackupRecord.Mms) expect(message.parts)
    }

    private fun expect(parts: List<FilePart>) {
        val (leftOut, content) = parts.partition { it.leftOut }
        if (content.size > MAX_CONTENT_PARTS || leftOut.size > MAX_LEFT_OUT_PARTS) refuse(FileProblem.OVER_LIMIT)
        if (parts.mapTo(HashSet()) { it.index }.size != parts.size) broken()
        parts.forEach(::add)
    }

    private fun add(part: FilePart) {
        val size = part.size
        if (part.index !in 0..MAX_PART_INDEX || (size ?: 0) < 0) broken()
        if (part.leftOut || size == null) return
        if (part.text != null) broken()
        if (size > MAX_ATTACHMENT_BYTES) refuse(FileProblem.OVER_LIMIT)
        if (size > 0) owed[part.index] = size
    }

    fun take(chunk: BackupRecord.Chunk) {
        if (chunk.bytes.size > CHUNK_BYTES) refuse(FileProblem.OVER_LIMIT)
        val next = owed.firstEntry() ?: broken()
        val left = next.value - chunk.bytes.size
        val isNext = chunk.n == n && chunk.part == next.key && chunk.chunk == nextChunk
        if (!isNext || chunk.bytes.isEmpty() || left < 0) broken()
        if (left == 0L) {
            owed.remove(chunk.part)
            nextChunk = 0
        } else {
            owed[chunk.part] = left
            nextChunk++
        }
    }

    /** Whether [part] of message [n] is the one whose [size] bytes come next, none of them given yet. */
    fun isAtStartOf(
        n: Int,
        part: Int,
        size: Long,
    ): Boolean = this.n == n && nextChunk == 0 && owed.firstEntry()?.let { it.key == part && it.value == size } == true

    /** Something other than a chunk comes: nothing may still be due. */
    fun end() {
        if (isDue) broken()
    }
}
