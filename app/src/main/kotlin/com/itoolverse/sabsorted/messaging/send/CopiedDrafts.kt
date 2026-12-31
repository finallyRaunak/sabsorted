package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.store.StoreDraft
import java.io.File
import java.security.MessageDigest
import java.util.Base64

private const val FIELDS = 7
private const val NONE = "-"

/**
 * A draft of another app that was copied into ours, so that it can be removed from Android's store later and is
 * not shown again. [sentDateMs] is the date of the message it was last sent in. [print] is of address and text,
 * so that no other draft that took the id is ever touched. While [pending] is set, the save of the copy has not
 * been seen to succeed, and it is the print of the text that was to be saved.
 */
internal data class Copied(
    val chatKey: String,
    val storeId: Long,
    val dateMs: Long,
    val print: String,
    val sentDateMs: Long? = null,
    val isCleared: Boolean = false,
    val pending: String? = null,
) {
    fun isOf(draft: StoreDraft) = storeId == draft.id && dateMs == draft.dateMs && print == printOf(draft)

    override fun toString() = "Copied($storeId)"
}

internal fun printOf(draft: StoreDraft): String = printOf("${draft.address}\u0000${draft.body}")

internal fun printOf(text: String): String =
    Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

/**
 * What was copied, in a small file of the app's private storage; it holds no message text. Used under the send
 * lock alone. A file that cannot be read counts as empty: the worst that follows is an old draft shown again.
 */
class CopiedDrafts(
    private val file: File,
    private val files: SafeFiles = SafeFiles(),
) {
    internal fun all(): List<Copied> =
        runCatching { if (file.exists()) file.readLines().mapNotNull(::read) else emptyList() }
            .getOrDefault(emptyList())

    /** False when nothing could be written; the file is then as it was. */
    internal fun change(change: (List<Copied>) -> List<Copied>): Boolean {
        val old = all()
        val new = change(old)
        return new == old || runCatching { files.replace(file, new.joinToString("") { line(it) + "\n" }) }.isSuccess
    }

    private fun line(copied: Copied) =
        listOf(
            Base64.getEncoder().encodeToString(copied.chatKey.toByteArray()),
            copied.storeId,
            copied.dateMs,
            copied.print,
            copied.sentDateMs ?: NONE,
            copied.isCleared,
            copied.pending ?: NONE,
        ).joinToString(" ")

    @Suppress("MagicNumber") // The places of line.
    private fun read(line: String): Copied? =
        runCatching {
            val field = line.split(' ').also { require(it.size == FIELDS) }
            Copied(
                chatKey = String(Base64.getDecoder().decode(field[0])),
                storeId = field[1].toLong(),
                dateMs = field[2].toLong(),
                print = field[3],
                sentDateMs = field[4].takeIf { it != NONE }?.toLong(),
                isCleared = field[5].toBooleanStrict(),
                pending = field[6].takeIf { it != NONE },
            )
        }.getOrNull()
}
