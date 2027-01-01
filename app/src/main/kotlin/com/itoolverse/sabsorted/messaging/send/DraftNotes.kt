package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val NOTES_FILE = "draft_notes"
private const val KEY_FILE = "draft_notes_key"
private const val ALGORITHM = "HmacSHA256"
private const val KEY_BYTES = 32
private const val MOST_HAND_INS = 100
private const val NONE = "-"
private const val COPY = "copy"
private const val HAND_IN = "in"
private const val COPY_FIELDS = 9
private const val HAND_IN_FIELDS = 4

/**
 * A draft of another app that was copied into ours, so that it can be removed from Android's store later and is
 * not shown again. [sentDateMs] is the date of the message it was last sent in. [print] is of address and text,
 * so that no other draft that took the id is ever touched.
 *
 * Two marks stand for a change that has not been seen to happen. [pending] is the print of the draft that is to
 * hold the copy. [clearing] is the print of the draft that is to be deleted.
 */
internal data class Copied(
    val chat: String,
    val storeId: Long,
    val dateMs: Long,
    val print: String,
    val sentDateMs: Long? = null,
    val isCleared: Boolean = false,
    val pending: String? = null,
    val clearing: String? = null,
) {
    override fun toString() = "Copied($storeId)"
}

/** A text another app handed in, by the id its hand-over had. [pending] is as in [Copied]. */
internal data class HandedIn(
    val id: String,
    val chat: String,
    val pending: String?,
)

internal data class Notes(
    val copies: List<Copied> = emptyList(),
    val handIns: List<HandedIn> = emptyList(),
)

/**
 * A small file of [folder], the app's private storage, written under the send lock alone. It holds no text, number
 * or chat key: each is a keyed hash, with a random key of this install in a file beside it, so that none can be
 * tried out.
 *
 * While either file cannot be read nothing is changed, so that no note is written away. A line that is damaged,
 * or a key file that is (and is then made anew), loses its notes: a draft of another app shows again and is
 * never removed, and a text handed in again is taken again.
 */
class DraftNotes(
    folder: File,
    private val files: SafeFiles = SafeFiles(),
    private val readText: (File) -> String = { it.readText() },
) {
    private val file = File(folder, NOTES_FILE)
    private val keyFile = File(folder, KEY_FILE)
    private var key: SecretKeySpec? = null

    /** Null while the key cannot be read, or a new one not be kept. */
    @Synchronized // Asked also outside the send lock: two first calls must not make two keys.
    internal fun hash(text: String): String? {
        val secret = key ?: loaded()?.also { key = it } ?: return null
        val mac = Mac.getInstance(ALGORITHM).apply { init(secret) }
        return Base64.getEncoder().encodeToString(mac.doFinal(text.toByteArray()))
    }

    /** Null when the file cannot be read, which is not the same as no notes. */
    internal fun read(): Notes? =
        runCatching {
            val lines = if (file.exists()) readText(file).lines().map { it.split(' ') } else emptyList()
            Notes(lines.mapNotNull(::copy), lines.mapNotNull(::handIn))
        }.getOrNull()

    /** False when the file cannot be read or written; it is then as it was. */
    internal fun change(change: (Notes) -> Notes): Boolean {
        val old = read() ?: return false
        val new = change(old).let { it.copy(handIns = it.handIns.takeLast(MOST_HAND_INS)) }
        return new == old || runCatching { files.replace(file, text(new)) }.isSuccess
    }

    private fun loaded(): SecretKeySpec? =
        runCatching {
            val kept = if (keyFile.exists()) decoded(readText(keyFile)) else null
            SecretKeySpec(kept ?: made(), ALGORITHM)
        }.getOrNull()

    private fun decoded(text: String) =
        runCatching { Base64.getDecoder().decode(text).takeIf { it.size == KEY_BYTES } }.getOrNull()

    private fun made(): ByteArray {
        val bytes = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        files.replace(keyFile, Base64.getEncoder().encodeToString(bytes))
        return bytes
    }

    private fun text(notes: Notes): String {
        val copies =
            notes.copies.map {
                listOf(
                    COPY,
                    it.chat,
                    it.storeId,
                    it.dateMs,
                    it.print,
                    it.sentDateMs ?: NONE,
                    it.isCleared,
                    it.pending ?: NONE,
                    it.clearing ?: NONE,
                )
            }
        val handIns = notes.handIns.map { listOf(HAND_IN, it.id, it.chat, it.pending ?: NONE) }
        return (copies + handIns).joinToString("") { it.joinToString(" ") + "\n" }
    }

    @Suppress("MagicNumber") // The places of text.
    private fun copy(field: List<String>): Copied? =
        runCatching {
            require(field.size == COPY_FIELDS && field[0] == COPY)
            Copied(
                chat = field[1],
                storeId = field[2].toLong(),
                dateMs = field[3].toLong(),
                print = field[4],
                sentDateMs = field[5].orNone()?.toLong(),
                isCleared = field[6].toBooleanStrict(),
                pending = field[7].orNone(),
                clearing = field[8].orNone(),
            )
        }.getOrNull()

    @Suppress("MagicNumber") // The places of text.
    private fun handIn(field: List<String>): HandedIn? =
        if (field.size == HAND_IN_FIELDS && field[0] == HAND_IN) {
            HandedIn(field[1], field[2], field[3].orNone())
        } else {
            null
        }

    private fun String.orNone() = takeIf { it != NONE }
}
