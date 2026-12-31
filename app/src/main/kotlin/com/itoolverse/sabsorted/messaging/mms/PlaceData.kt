// Where a video, a GIF or a moving WebP was made may be written in it. In MP4 and 3GP the boxes that hold it
// are turned into empty ones of the same length; elsewhere it is only told. Sizes in these files are anyone's:
// every walk goes forward only and is bounded.

@file:Suppress("MagicNumber") // Offsets in the headers of the three formats.

package com.itoolverse.sabsorted.messaging.mms

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

private const val MAX_BOXES = 10_000
private const val MAX_DEPTH = 8
private const val SEARCHED_BYTES = 4 * 1024 * 1024
private const val BOX_HEADER = 8
private const val LONG_HEADER = 16
private const val CHUNK_HEADER = 8
private const val RIFF_HEADER = 12
private const val ZEROS = 4 * 1024
private const val NAMED_BYTES = 64 * 1024L

/** A box that holds others. */
private val HOLDERS = setOf("moov", "trak", "mdia", "udta", "meta", "ilst")
private val PLACES = setOf("\u00A9xyz", "loci")

/** Takes out of [file] what can be taken in place. True when it may still say where it was made. */
internal fun stripPlace(file: File): Boolean =
    try {
        RandomAccessFile(file, "rw").use {
            val head = it.text(0, RIFF_HEADER)
            when {
                // Only the start of a long one is searched.
                head.startsWith("GIF8") -> {
                    it.length() > SEARCHED_BYTES || it.text(0, SEARCHED_BYTES).contains("XMP DataXMP")
                }

                head.startsWith("RIFF") && head.endsWith("WEBP") -> {
                    Riff(it).holdsPlace()
                }

                head.drop(4).startsWith("ftyp") -> {
                    Boxes(it).strip(0, it.length(), 0)
                }

                else -> {
                    false
                }
            }
        }
    } catch (ignored: IOException) {
        true
    }

// One byte to a character. Shorter than asked at the end of the file.
private fun RandomAccessFile.text(
    at: Long,
    length: Int,
): String {
    val bytes = ByteArray(minOf(length.toLong(), length() - at).coerceAtLeast(0).toInt())
    seek(at)
    readFully(bytes)
    return String(bytes, Charsets.ISO_8859_1)
}

private fun number(bytes: String) = bytes.fold(0L) { all, char -> (all shl Byte.SIZE_BITS) or char.code.toLong() }

private class Riff(
    private val file: RandomAccessFile,
) {
    @Suppress("ReturnCount") // Found, or a size that cannot be right.
    fun holdsPlace(): Boolean {
        var at = RIFF_HEADER.toLong()
        var seen = 0
        while (at + CHUNK_HEADER <= file.length() && seen++ < MAX_BOXES) {
            val header = file.text(at, CHUNK_HEADER)
            if (header.startsWith("EXIF") || header.startsWith("XMP ")) return true
            // The size is the low byte first, and a chunk of odd size is followed by one byte.
            val size = number(header.drop(4).reversed())
            if (size > file.length() - at - CHUNK_HEADER) return true
            at += CHUNK_HEADER + size + size % 2
        }
        // Stopped with chunks still to come.
        return at + CHUNK_HEADER <= file.length()
    }
}

private class Boxes(
    private val file: RandomAccessFile,
) {
    private var seen = 0

    /** The boxes from [start] to [end]. True when place data is left in them. */
    fun strip(
        start: Long,
        end: Long,
        depth: Int,
    ): Boolean {
        var at = start
        var isLeft = false
        while (at + BOX_HEADER <= end && seen++ < MAX_BOXES) {
            val header = file.text(at, LONG_HEADER)
            var size = number(header.take(4))
            var headed = BOX_HEADER
            if (size == 1L) {
                size = number(header.drop(BOX_HEADER))
                headed = LONG_HEADER
            } else if (size == 0L) {
                size = end - at
            }
            if (size < headed || size > end - at) return true
            isLeft = one(header.substring(4, BOX_HEADER), at, at + headed, at + size, depth) || isLeft
            at += size
        }
        // Stopped with boxes still to come.
        return isLeft || at + BOX_HEADER <= end
    }

    private fun one(
        type: String,
        at: Long,
        content: Long,
        end: Long,
        depth: Int,
    ): Boolean =
        when {
            type in PLACES -> {
                empty(at, content, end)
                false
            }

            type in HOLDERS && depth >= MAX_DEPTH -> {
                true
            }

            type in HOLDERS -> {
                // In MP4 a meta box starts with a version; in a QuickTime file its boxes follow at once.
                val isVersioned = type == "meta" && file.text(content + 4, 4) != "hdlr"
                strip(if (isVersioned) content + 4 else content, end, depth + 1)
            }

            // A place named among keys, or in a packet of XMP.
            type == "keys" || type == "uuid" || type == "XMP_" -> {
                val inside = file.text(content, minOf(end - content, NAMED_BYTES).toInt())
                end - content > NAMED_BYTES || "location" in inside || "GPS" in inside
            }

            else -> {
                false
            }
        }

    private fun empty(
        at: Long,
        content: Long,
        end: Long,
    ) {
        file.seek(at + 4)
        file.write("free".toByteArray())
        val zeros = ByteArray(ZEROS)
        file.seek(content)
        var left = end - content
        while (left > 0) {
            val count = minOf(left, ZEROS.toLong()).toInt()
            file.write(zeros, 0, count)
            left -= count
        }
    }
}
