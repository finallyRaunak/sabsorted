package com.itoolverse.sabsorted.messaging.mms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class ShrinkerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val codec = FakeCodec()

    private fun file(bytes: ByteArray): File = folder.newFile().apply { writeBytes(bytes) }

    private fun shrink(
        longSide: Int,
        limit: Long,
    ) = Shrinker(codec).shrink(file(photo(longSide)), limit)

    @Test
    fun itEndsAtOrUnderTheLimit() {
        listOf(400_000L, 300_000L, 100_000L, 10_000L, 5_632L).forEach { limit ->
            val made = shrink(8_000, limit) as Shrunk.Made
            assertTrue("$limit: ${made.bytes.size}", made.bytes.size <= limit)
        }
        assertEquals(0, codec.open)
    }

    @Test
    fun orSaysItCannotAfterABoundedNumberOfTries() {
        assertEquals(Shrunk.TooLarge, shrink(8_000, 100))
        assertEquals(8, codec.opened.size)
        assertEquals(24, codec.encodes)
    }

    @Test
    fun aSmallPictureIsNotTriedAtSizesAboveItsOwn() {
        assertEquals(Shrunk.TooLarge, shrink(500, 100))
        assertEquals(listOf(2048, 480, 320), codec.opened)
    }

    @Test
    fun oneThatCannotBeDecodedIsSaidToBeUnreadable() {
        assertEquals(Shrunk.Unreadable, Shrinker(codec).shrink(file(byteArrayOf(1, 2)), 1_000))
    }

    // A JPEG with an EXIF block whose one entry is the orientation.
    private fun jpeg(
        orientation: Int,
        isLittle: Boolean,
    ): ByteArray {
        val tiff = ByteArrayOutputStream()

        fun number(
            value: Int,
            size: Int,
        ) = repeat(size) { tiff.write(value shr 8 * if (isLittle) it else size - 1 - it) }

        tiff.write((if (isLittle) "II" else "MM").toByteArray())
        number(42, 2)
        number(8, 4)
        number(1, 2)
        number(0x0112, 2)
        number(3, 2)
        number(1, 4)
        number(orientation, 2)
        number(0, 2)
        val exif = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff.toByteArray()
        val start = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte())
        return start + byteArrayOf(0, (exif.size + 2).toByte()) + exif
    }

    @Test
    fun theOrientationOfAPhotoIsRead() {
        (1..8).forEach {
            assertEquals(it, orientationOf(file(jpeg(it, isLittle = true))))
            assertEquals(it, orientationOf(file(jpeg(it, isLittle = false))))
        }
        assertEquals(1, orientationOf(file(jpeg(9, isLittle = true))))
    }

    @Test
    fun cutOrMadeUpBytesAreUpright() {
        val whole = jpeg(6, isLittle = true)
        (0 until whole.size - 4).forEach { assertEquals(1, orientationOf(file(whole.copyOf(it)))) }
        val random = kotlin.random.Random(1)
        repeat(200) {
            val bytes = whole.copyOf()
            repeat(3) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            assertTrue(orientationOf(file(bytes)) in 1..8)
        }
    }
}
