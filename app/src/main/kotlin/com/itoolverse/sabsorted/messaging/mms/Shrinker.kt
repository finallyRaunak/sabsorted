// Making a picture small enough, in a bounded number of tries, without ever holding the whole original.

package com.itoolverse.sabsorted.messaging.mms

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The long side of each try, and the qualities tried at each: 24 tries at most, 8 decodes. */
@Suppress("MagicNumber") // The steps themselves.
private val SIDES = listOf(2048, 1600, 1280, 1024, 800, 640, 480, 320)

@Suppress("MagicNumber")
private val QUALITIES = listOf(85, 70, 55)

/** A decoded picture, turned upright. */
interface Picture : AutoCloseable {
    val longSide: Int

    /** As a JPEG with no data about the picture: no place, no time, no camera. */
    fun writeJpeg(
        out: OutputStream,
        quality: Int,
    ): Boolean
}

fun interface PictureCodec {
    /**
     * The picture of [file], its long side [maxSide] or less, turned as [orientation] of EXIF says. It is read
     * in a smaller size from the start. Null when it cannot be decoded.
     */
    fun open(
        file: File,
        maxSide: Int,
        orientation: Int,
    ): Picture?
}

internal sealed interface Shrunk {
    class Made(
        val bytes: ByteArray,
    ) : Shrunk

    data object TooLarge : Shrunk

    data object Unreadable : Shrunk
}

/** Away from the main thread, and under no lock. */
class Shrinker(
    private val codec: PictureCodec,
) {
    @Suppress("ReturnCount") // It ends at the first try that fits, or that cannot be made.
    internal fun shrink(
        file: File,
        maxBytes: Long,
    ): Shrunk {
        val orientation = orientationOf(file)
        var last = Int.MAX_VALUE
        for (side in SIDES) {
            // A picture smaller than this side came out the same at the one before.
            if (side >= last) continue
            val picture = codec.open(file, side, orientation) ?: return Shrunk.Unreadable
            picture.use {
                atSize(it, maxBytes)?.let { end -> return end }
                last = it.longSide
            }
        }
        return Shrunk.TooLarge
    }

    // Null when no quality brings this size under the limit.
    @Suppress("ReturnCount") // It ends at the first try that fits, or that cannot be made.
    private fun atSize(
        picture: Picture,
        maxBytes: Long,
    ): Shrunk? {
        for (quality in QUALITIES) {
            val out = ByteArrayOutputStream()
            if (!picture.writeJpeg(out, quality)) return Shrunk.Unreadable
            if (out.size() <= maxBytes) return Shrunk.Made(out.toByteArray())
        }
        return null
    }
}

private const val UPRIGHT = 1
private const val TURNS = 8
private const val MARKER = 0xFF
private const val START = 0xD8
private const val APP1 = 0xE1
private const val SCAN = 0xDA
private const val ORIENTATION_TAG = 0x0112
private const val HEAD_BYTES = 256 * 1024

/** The EXIF orientation of a JPEG, 1 to 8; 1 for any other file and where it cannot be told. */
internal fun orientationOf(file: File): Int =
    try {
        file.inputStream().use { orientationIn(head(it)) }
    } catch (ignored: IOException) {
        UPRIGHT
    }

private fun head(stream: InputStream): ByteArray {
    val buffer = ByteArray(HEAD_BYTES)
    var length = 0
    while (length < buffer.size) {
        val read = stream.read(buffer, length, buffer.size - length)
        if (read < 0) break
        length += read
    }
    return buffer.copyOf(length)
}

// The bytes are anyone's: every read is checked, and the walk goes forward only.
@Suppress("MagicNumber", "ReturnCount") // The offsets of JPEG and TIFF.
private fun orientationIn(bytes: ByteArray): Int {
    fun at(index: Int) = bytes.getOrNull(index)?.toInt()?.and(MARKER) ?: -1

    if (at(0) != MARKER || at(1) != START) return UPRIGHT
    var segment = 2
    while (at(segment) == MARKER && at(segment + 1) != SCAN && at(segment + 2) >= 0) {
        val length = at(segment + 2) * 256 + at(segment + 3)
        val data = segment + 4
        val isExif = at(segment + 1) == APP1 && "Exif".indices.all { at(data + it) == "Exif"[it].code }
        if (isExif) return tagIn(bytes, data + 6)
        if (length < 2) break
        segment += 2 + length
    }
    return UPRIGHT
}

@Suppress("MagicNumber") // The layout of a TIFF directory.
private fun tagIn(
    bytes: ByteArray,
    tiff: Int,
): Int {
    val isLittle = bytes.getOrNull(tiff) == 'I'.code.toByte()

    fun number(
        offset: Long,
        size: Int,
    ): Long {
        val from = tiff + offset
        if (from < 0 || from + size > bytes.size) return -1
        return (0 until size).fold(0L) { value, index ->
            val place = if (isLittle) size - 1 - index else index
            (value shl 8) or (bytes[from.toInt() + place].toLong() and 0xFF)
        }
    }

    val directory = number(4, 4)
    if (directory < 0) return UPRIGHT
    val count = number(directory, 2)
    val entry =
        (0 until count).asSequence().map { directory + 2 + it * 12 }.firstOrNull {
            number(it, 2) == ORIENTATION_TAG.toLong()
        }
    val value = entry?.let { number(it + 8, 2) }?.toInt()
    return value?.takeIf { it in UPRIGHT..TURNS } ?: UPRIGHT
}
