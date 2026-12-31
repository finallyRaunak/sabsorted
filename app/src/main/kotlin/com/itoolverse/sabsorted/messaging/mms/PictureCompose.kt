// The encoded message from the text and the attached files, at or under the network's limit, which counts for all
// of it: headers, text and parts. Pictures are made smaller; every other file fits as it is or is refused.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.OutgoingPart
import com.itoolverse.sabsorted.messaging.mms.pdu.writeSendRequest

private const val TEXT_NAME = "text_0.txt"
private const val JPEG_TYPE = "image/jpeg"

/** A length is written in one to five octets: what a part's data adds beside itself once it is there. */
private const val LENGTH_ROOM = 4
private const val MAX_PART_NAME = 60

/** One file as it will be sent: for the person to see before sending. */
class PreviewItem(
    val label: String,
    val type: String,
    val bytes: ByteArray,
    /** The file may still say where it was made. */
    val mayHoldPlace: Boolean,
) {
    override fun toString() = "PreviewItem(${bytes.size} bytes)"
}

internal sealed interface Composition {
    class Made(
        val pdu: ByteArray,
        val items: List<PreviewItem>,
    ) : Composition

    class Refused(
        val reason: PictureRefusal,
    ) : Composition
}

private class Refusal(
    val reason: PictureRefusal,
) : RuntimeException()

/** Slow, for it may make pictures smaller: never on the main thread and never under a lock. */
class PictureCompose(
    private val files: SendFiles,
    private val shrinker: Shrinker,
) {
    // The exception carries the answer and nothing else; the parameters are those of one message.
    @Suppress("SwallowedException", "LongParameterList")
    internal fun compose(
        transactionId: String,
        to: List<String>,
        body: String,
        attached: List<Attachment>,
        maxBytes: Int,
        dateSeconds: Long,
    ): Composition =
        try {
            Composing(transactionId, to, body, attached, maxBytes, dateSeconds).run()
        } catch (e: Refusal) {
            Composition.Refused(e.reason)
        }

    private inner class Composing(
        private val transactionId: String,
        private val to: List<String>,
        body: String,
        private val attached: List<Attachment>,
        private val maxBytes: Int,
        private val dateSeconds: Long,
    ) {
        private val text =
            listOfNotNull(
                body.takeIf { it.isNotBlank() }?.let { OutgoingPart("text/plain", TEXT_NAME, it.toByteArray()) },
            )
        private val names = attached.mapIndexed(::partName)
        private val data = arrayOfNulls<ByteArray>(attached.size)

        fun run(): Composition {
            keepUnchanged()
            shrinkStills()
            val pdu = write()
            if (pdu.size > maxBytes) tooLarge()
            val items =
                attached.indices.map {
                    val one = attached[it]
                    PreviewItem(one.label, typeSent(one), data[it]!!, one.mayHoldPlace)
                }
            return Composition.Made(pdu, items)
        }

        private fun typeSent(one: Attachment) = if (one.isStill) JPEG_TYPE else sentType(one.type)

        private fun tooLarge(): Nothing = throw Refusal(PictureRefusal.TooLarge(maxBytes))

        private fun unreadable(): Nothing = throw Refusal(PictureRefusal.Unreadable)

        // Their sizes are asked first, so that a large file is never read only to be refused.
        private fun keepUnchanged() {
            val kept = attached.indices.filterNot { attached[it].isStill }
            if (kept.sumOf { files.size(attached[it].file) } > maxBytes) tooLarge()
            kept.forEach { data[it] = files.read(attached[it].file)?.takeIf { bytes -> bytes.isNotEmpty() } }
            if (kept.any { data[it] == null }) unreadable()
        }

        // The smallest first, so that what it does not need of its share goes to the larger ones.
        private fun shrinkStills() {
            val stills = attached.indices.filter { attached[it].isStill }.sortedBy { files.size(attached[it].file) }
            if (stills.isEmpty()) return
            var room = (maxBytes - write().size - LENGTH_ROOM * stills.size).toLong()
            stills.forEachIndexed { done, index ->
                if (room <= 0) tooLarge()
                val name = attached[index].file
                if (files.size(name) <= 0) unreadable()
                when (val shrunk = shrinker.shrink(files.file(name), room / (stills.size - done))) {
                    is Shrunk.Made -> {
                        data[index] = shrunk.bytes
                        room -= shrunk.bytes.size
                    }

                    Shrunk.TooLarge -> {
                        tooLarge()
                    }

                    Shrunk.Unreadable -> {
                        unreadable()
                    }
                }
            }
        }

        private fun write() =
            writeSendRequest(
                transactionId,
                to,
                withLayout(
                    text +
                        attached.indices.map {
                            OutgoingPart(typeSent(attached[it]), names[it], data[it] ?: ByteArray(0))
                        },
                ),
                dateSeconds = dateSeconds,
            )
    }
}

// Plain ASCII, unlike any other part's: the place in front keeps two of one name apart.
private fun partName(
    index: Int,
    one: Attachment,
): String {
    val plain = one.label.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" }
    val base = if (one.isStill) plain.substringBeforeLast('.') else plain
    val name = base.takeLast(MAX_PART_NAME).trim('.').ifEmpty { "file" }
    return "${index + 1}-$name" + if (one.isStill) ".jpg" else ""
}
