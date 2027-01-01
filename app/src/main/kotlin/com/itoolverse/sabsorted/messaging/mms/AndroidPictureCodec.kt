package com.itoolverse.sabsorted.messaging.mms

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.OutputStream

/**
 * [PictureCodec] over Android's own decoder. The decoder is told to keep every n-th pixel, so that a photo of
 * many megapixels never stands whole in memory. What shows through is drawn white, as a JPEG has no such thing.
 */
class AndroidPictureCodec : PictureCodec {
    // Running out of memory here is of one picture's size, and the message is then refused, not the app ended.
    @Suppress("SwallowedException", "TooGenericExceptionCaught")
    override fun open(
        file: File,
        maxSide: Int,
        orientation: Int,
    ): Picture? =
        try {
            decode(file, maxSide)?.let { BitmapPicture(upright(it, maxSide, orientation)) }
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: Exception) {
            null
        }

    private fun decode(
        file: File,
        maxSide: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val long = maxOf(bounds.outWidth, bounds.outHeight)
        if (long <= 0) return null
        var sample = 1
        // Down to less than twice what is wanted; the rest is scaled.
        while (long / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    @Suppress("MagicNumber") // The eight orientations of EXIF.
    private fun upright(
        source: Bitmap,
        maxSide: Int,
        orientation: Int,
    ): Bitmap {
        val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
        val matrix = Matrix().apply { setScale(scale, scale) }
        when (orientation) {
            2 -> matrix.postScale(-1f, 1f)
            3 -> matrix.postRotate(180f)
            4 -> matrix.postScale(1f, -1f)
            5 -> matrix.apply { postRotate(90f) }.postScale(-1f, 1f)
            6 -> matrix.postRotate(90f)
            7 -> matrix.apply { postRotate(270f) }.postScale(-1f, 1f)
            8 -> matrix.postRotate(270f)
        }
        val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
        matrix.mapRect(bounds)
        matrix.postTranslate(-bounds.left, -bounds.top)
        val width = bounds.width().toInt().coerceAtLeast(1)
        val height = bounds.height().toInt().coerceAtLeast(1)
        val target = createBitmap(width, height)
        Canvas(target).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, matrix, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        source.recycle()
        return target
    }

    private class BitmapPicture(
        private val bitmap: Bitmap,
    ) : Picture {
        override val longSide get() = maxOf(bitmap.width, bitmap.height)

        override fun writeJpeg(
            out: OutputStream,
            quality: Int,
        ) = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)

        override fun close() = bitmap.recycle()
    }
}
