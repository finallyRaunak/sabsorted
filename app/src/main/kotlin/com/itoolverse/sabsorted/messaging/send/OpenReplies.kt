package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File
import java.util.Base64

private const val FILE = "open_replies"

/** After this an answer that still cannot be dealt with is told as not sent, and given up. */
private const val KEPT_MS = 7 * 86_400_000L

private const val NONE = "-"

/** An answer typed into an alert that is not yet sent or kept, and told where it has to be. */
class OpenReply(
    val stamp: ReplyStamp,
    val tag: String,
    val heard: Long,
    val chatKey: String?,
    val text: String,
) {
    override fun toString() = "OpenReply(content hidden)"
}

/**
 * The answers that are being worked on, in a small file of the app's private storage. It is written before
 * anything else is done with an answer, and holds its text: Android does not give the broadcast of an ended
 * process again, so this is all that is left of it. An entry goes as soon as the answer is dealt with. Nothing
 * here throws.
 */
class OpenReplies(
    folder: File,
    private val files: SafeFiles = SafeFiles(),
    private val clock: () -> Long,
) {
    private val file = File(folder, FILE)

    /** The answers that are not in the file yet: it could not be read or written. */
    private val waiting = ArrayList<OpenReply>()

    @Synchronized
    fun add(reply: OpenReply) {
        waiting += reply
        bringUpToDate()
    }

    @Synchronized
    fun all(): List<OpenReply> = bringUpToDate()

    fun isOld(reply: OpenReply) = clock() - reply.stamp.dateMs > KEPT_MS

    @Synchronized
    fun remove(id: Long) {
        waiting.removeAll { it.stamp.id == id }
        bringUpToDate(without = id)
    }

    // Returns all that is held, and writes the file where that differs from it. A file that cannot be read is
    // never written over.
    private fun bringUpToDate(without: Long? = null): List<OpenReply> {
        val stored = read() ?: return waiting.toList()
        val all = (stored + waiting).filter { it.stamp.id != without }
        if (all != stored && write(all)) waiting.clear()
        return all
    }

    // Null where the file cannot be read.
    private fun read(): List<OpenReply>? =
        quietly(null) {
            file
                .takeIf { it.exists() }
                ?.readLines()
                .orEmpty()
                .mapNotNull(::replyOf)
        }

    private fun write(all: List<OpenReply>): Boolean {
        val lines =
            all.joinToString("") {
                val chat = it.chatKey?.let(::coded) ?: NONE
                "${it.stamp.dateMs} ${it.heard} ${coded(it.tag)} $chat ${coded(it.text)} ${it.stamp.id}\n"
            }
        return quietly(false) {
            files.replace(file, lines)
            true
        }
    }

    @Suppress("MagicNumber") // The places of write.
    private fun replyOf(line: String) =
        quietly(null) {
            val field = line.split(' ')
            val chat = field[3].takeUnless { it == NONE }?.let(::decoded)
            val date = field[0].toLong()
            // With a damaged id the text is still there to keep.
            val stamp = field.getOrNull(5)?.toLongOrNull()?.let { ReplyStamp(date, it) } ?: stampWithoutId(date, line)
            OpenReply(stamp, decoded(field[2]), field[1].toLong(), chat, decoded(field[4]))
        }

    private fun coded(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    private fun decoded(text: String) = String(Base64.getDecoder().decode(text))
}
