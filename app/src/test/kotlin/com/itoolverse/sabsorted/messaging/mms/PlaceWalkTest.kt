package com.itoolverse.sabsorted.messaging.mms

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A file that could not be walked to its end may hold a place. */
class PlaceWalkTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun file(bytes: ByteArray): File = folder.newFile().apply { writeBytes(bytes) }

    private fun ascii(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    private fun size(value: Int) = ByteArray(4) { (value shr 8 * (3 - it)).toByte() }

    private fun box(
        type: String,
        content: ByteArray = ByteArray(0),
    ) = size(8 + content.size) + ascii(type) + content

    private val start = box("ftyp", ascii("isom0000isom"))

    @Test
    fun aBadBoxSizeIsNotTheEnd() {
        assertTrue(stripPlace(file(start + size(4) + ascii("moov") + ByteArray(20))))
        assertTrue(stripPlace(file(start + size(4_000) + ascii("moov") + ByteArray(20))))
    }

    @Test
    fun tooManyBoxesAreNotAllWalked() {
        val many = (1..10_100).fold(java.io.ByteArrayOutputStream()) { all, _ -> all.apply { write(box("free")) } }

        assertTrue(stripPlace(file(start + many.toByteArray())))
    }

    @Test
    fun boxesTooDeepAreNotWalked() {
        val deep = (1..12).fold(box("free")) { inside, _ -> box("udta", inside) }

        assertTrue(stripPlace(file(start + deep)))
    }

    @Test
    fun aBadChunkSizeAndAVeryLongGifAreNotTheEnd() {
        val webp = ascii("RIFF0000WEBPVP8X") + byteArrayOf(0, 0, 1, 0) + ByteArray(10)

        assertTrue(stripPlace(file(webp)))
        assertTrue(stripPlace(file(ascii("GIF89a") + ByteArray(5 * 1024 * 1024))))
    }
}
