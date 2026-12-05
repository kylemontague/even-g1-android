package com.even.g1

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min

/**
 * Android-image helpers on top of [G1Bmp]: converts [Bitmap]s, image files, and
 * RGBA byte arrays into the 576x136 1-bit Even G1 BMP format.
 */
public object G1BmpImages {

    /**
     * Converts any [Bitmap] to a 9,854-byte Even G1 576x136 1-bit monochrome BMP.
     * The bitmap is drawn centered onto a black 576x136 canvas honoring [options.padding],
     * [options.offsetY], and [options.fit], then thresholded (optionally Floyd-Steinberg dithered).
     */
    public fun fromBitmap(
        bitmap: Bitmap,
        options: BmpSendOptions = BmpSendOptions(),
    ): ByteArray {
        val canvas = Bitmap.createBitmap(G1Bmp.G1_BMP_WIDTH, G1Bmp.G1_BMP_HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvas)
        c.drawColor(android.graphics.Color.BLACK)

        val safePad = options.padding.coerceIn(0, 48)
        val safeOffsetY = options.offsetY.coerceIn(-G1Bmp.G1_BMP_HEIGHT, G1Bmp.G1_BMP_HEIGHT)
        val availW = max(1, G1Bmp.G1_BMP_WIDTH - safePad * 2)
        val availH = max(1, G1Bmp.G1_BMP_HEIGHT - safePad * 2)

        val drawW: Float
        val drawH: Float
        if (options.fit == BmpFitMode.STRETCH || bitmap.width <= 0 || bitmap.height <= 0) {
            drawW = availW.toFloat()
            drawH = availH.toFloat()
        } else {
            val scaleX = availW.toFloat() / bitmap.width
            val scaleY = availH.toFloat() / bitmap.height
            val scale = if (options.fit == BmpFitMode.COVER) max(scaleX, scaleY) else min(scaleX, scaleY)
            drawW = bitmap.width * scale
            drawH = bitmap.height * scale
        }
        val dx = safePad + (availW - drawW) / 2f
        val dy = safePad + (availH - drawH) / 2f + safeOffsetY

        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        c.drawBitmap(bitmap, null, android.graphics.RectF(dx, dy, dx + drawW, dy + drawH), paint)

        val pixels = IntArray(G1Bmp.G1_BMP_WIDTH * G1Bmp.G1_BMP_HEIGHT)
        canvas.getPixels(pixels, 0, G1Bmp.G1_BMP_WIDTH, 0, 0, G1Bmp.G1_BMP_WIDTH, G1Bmp.G1_BMP_HEIGHT)

        return G1Bmp.encodeMonochromeBmp(
            pixels,
            G1Bmp.G1_BMP_WIDTH,
            G1Bmp.G1_BMP_HEIGHT,
            BmpEncodeOptions(
                threshold = options.threshold,
                alphaThreshold = options.alphaThreshold,
                dither = options.dither,
                invert = options.invert,
                offsetY = 0,
            ),
        )
    }

    /** Decodes an image file/resource byte array (PNG/JPEG/WebP) and converts it to a G1 BMP. */
    public fun fromEncodedImage(
        encoded: ByteArray,
        options: BmpSendOptions = BmpSendOptions(),
    ): ByteArray {
        val bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.size)
            ?: throw IllegalArgumentException("Could not decode image bytes.")
        return fromBitmap(bitmap, options)
    }

    /**
     * Accepts either an already-encoded 576x136 1-bit G1 BMP ([G1Bmp.isValidG1Bmp]) or an
     * arbitrary ARGB int array sized [G1Bmp.G1_BMP_WIDTH] x [G1Bmp.G1_BMP_HEIGHT].
     */
    public fun fromPixels(pixels: IntArray, options: BmpSendOptions = BmpSendOptions()): ByteArray =
        G1Bmp.encodeMonochromeBmp(
            pixels,
            G1Bmp.G1_BMP_WIDTH,
            G1Bmp.G1_BMP_HEIGHT,
            BmpEncodeOptions(
                threshold = options.threshold,
                alphaThreshold = options.alphaThreshold,
                dither = options.dither,
                invert = options.invert,
            ),
        )
}
