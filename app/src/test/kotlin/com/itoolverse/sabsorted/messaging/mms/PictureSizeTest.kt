package com.itoolverse.sabsorted.messaging.mms

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.OutputStream

private const val AT_BEST = 60_000

/** A picture of [AT_BEST] bytes at the best quality, and much smaller at the next. */
private object TwoSizes : PictureCodec {
    override fun open(
        file: File,
        maxSide: Int,
        orientation: Int,
    ) = object : Picture {
        override val longSide = maxSide

        override fun writeJpeg(
            out: OutputStream,
            quality: Int,
        ) = true.also { out.write(ByteArray(if (quality == 85) AT_BEST else AT_BEST / 4)) }

        override fun close() = Unit
    }
}

/** The limit is of the whole message: headers, layout, text and parts. */
class PictureSizeTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val files by lazy { SendFiles(folder.root) }

    private fun compose(
        limit: Int,
        body: String,
        vararg attached: Attachment,
    ) = PictureCompose(files, Shrinker(TwoSizes))
        .compose("T1", listOf(ASHA), body, attached.toList(), limit, dateSeconds = 1)

    @Test
    fun aPictureThatFitsAtSomeQualityIsNeverRefused() {
        files.write("a1", byteArrayOf(1))
        val picture = Attachment("a1", "image/jpeg", "x.jpg")

        (AT_BEST..AT_BEST + 1_000).forEach { limit ->
            val made = compose(limit, "made up", picture)
            assertTrue("$limit", made is Composition.Made && made.pdu.size <= limit)
        }
    }

    @Test
    fun aTextAloneCanBeTooMuch() {
        assertTrue(compose(1_000, "x".repeat(5_000)) is Composition.Refused)
    }
}
