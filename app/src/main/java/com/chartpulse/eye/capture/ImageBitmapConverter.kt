package com.chartpulse.eye.capture

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.Image

/**
 * Converts an RGBA_8888 ImageReader frame into an independent Bitmap.
 * Handles rowStride and pixelStride.
 * The caller remains responsible for closing the source Image.
 */
object ImageBitmapConverter {

    fun convert(image: Image): Bitmap? {
        if (image.format != PixelFormat.RGBA_8888) return null

        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer.duplicate()

        val width = image.width
        val height = image.height
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride

        if (width <= 0 || height <= 0 || pixelStride < 4) return null

        val base = buffer.position()
        val lastByte = base.toLong() +
            (height - 1L) * rowStride +
            (width - 1L) * pixelStride + 4L

        if (lastByte > buffer.limit().toLong()) return null

        val pixelCount = try {
            Math.multiplyExact(width, height)
        } catch (_: ArithmeticException) {
            return null
        }

        val pixels = IntArray(pixelCount)

        for (y in 0 until height) {
            val rowOffset = base + y * rowStride

            for (x in 0 until width) {
                val offset = rowOffset + x * pixelStride

                val r = buffer.get(offset).toInt() and 0xFF
                val g = buffer.get(offset + 1).toInt() and 0xFF
                val b = buffer.get(offset + 2).toInt() and 0xFF
                val a = buffer.get(offset + 3).toInt() and 0xFF

                pixels[y * width + x] =
                    (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        return Bitmap.createBitmap(
            pixels,
            width,
            height,
            Bitmap.Config.ARGB_8888
        )
    }
}
