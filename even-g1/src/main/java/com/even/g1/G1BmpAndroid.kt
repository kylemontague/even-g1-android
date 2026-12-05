package com.even.g1

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.min

/**
 * Android-image helpers on top of [G1Bmp]: converts Bitmaps, drawable resources,
 * vector drawables, content Uris, view snapshots, and RGBA buffers into the
 * 576x136 1-bit Even G1 BMP format. All CPU work is safe to call from any thread;
 * the client wraps conversions in `Dispatchers.Default` for you.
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
        val target = newCanvas()
        val canvas = Canvas(target)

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
        canvas.drawBitmap(bitmap, null, android.graphics.RectF(dx, dy, dx + drawW, dy + drawH), paint)

        return encodeCanvas(target, options)
    }

    /**
     * Renders any [Drawable] (vector drawable, layer-list, adaptive icon, ...) onto
     * the 576x136 canvas with the same fit/padding/offset rules as [fromBitmap] and
     * converts it to a G1 BMP. Drawables without intrinsic sizes fill the available area.
     */
    public fun fromDrawable(
        drawable: Drawable,
        options: BmpSendOptions = BmpSendOptions(),
    ): ByteArray {
        val target = newCanvas()
        val canvas = Canvas(target)

        val safePad = options.padding.coerceIn(0, 48)
        val safeOffsetY = options.offsetY.coerceIn(-G1Bmp.G1_BMP_HEIGHT, G1Bmp.G1_BMP_HEIGHT)
        val availW = max(1, G1Bmp.G1_BMP_WIDTH - safePad * 2)
        val availH = max(1, G1Bmp.G1_BMP_HEIGHT - safePad * 2)

        val intrinsicW = drawable.intrinsicWidth
        val intrinsicH = drawable.intrinsicHeight
        val drawW: Float
        val drawH: Float
        if (options.fit == BmpFitMode.STRETCH || intrinsicW <= 0 || intrinsicH <= 0) {
            drawW = availW.toFloat()
            drawH = availH.toFloat()
        } else {
            val scaleX = availW.toFloat() / intrinsicW
            val scaleY = availH.toFloat() / intrinsicH
            val scale = if (options.fit == BmpFitMode.COVER) max(scaleX, scaleY) else min(scaleX, scaleY)
            drawW = intrinsicW * scale
            drawH = intrinsicH * scale
        }
        val dx = safePad + (availW - drawW) / 2f
        val dy = safePad + (availH - drawH) / 2f + safeOffsetY

        drawable.setBounds(
            dx.toInt(),
            dy.toInt(),
            (dx + drawW).toInt().coerceAtLeast(dx.toInt() + 1),
            (dy + drawH).toInt().coerceAtLeast(dy.toInt() + 1),
        )
        drawable.draw(canvas)
        return encodeCanvas(target, options)
    }

    /** Loads a drawable resource (`R.drawable.*`, vectors included) and converts it via [fromDrawable]. */
    public fun fromResource(
        context: Context,
        resId: Int,
        options: BmpSendOptions = BmpSendOptions(),
    ): ByteArray {
        val drawable = ContextCompat.getDrawable(context, resId)
            ?: throw IllegalArgumentException("Drawable resource $resId could not be loaded.")
        return fromDrawable(drawable, options)
    }

    /**
     * Decodes an image [Uri] (photo picker, camera output, downloaded file, ...) with
     * power-of-two downsampling so multi-megapixel photos are never fully decoded, then
     * converts it via [fromBitmap].
     */
    public fun fromUri(
        context: Context,
        uri: Uri,
        options: BmpSendOptions = BmpSendOptions(),
    ): ByteArray {
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: throw IllegalArgumentException("Could not open image at $uri.")

        var sampleSize = 1
        while (
            bounds.outWidth / (sampleSize * 2) >= G1Bmp.G1_BMP_WIDTH &&
            bounds.outHeight / (sampleSize * 2) >= G1Bmp.G1_BMP_HEIGHT
        ) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: throw IllegalArgumentException("Could not decode image at $uri.")
        return fromBitmap(bitmap, options)
    }

    /**
     * Snapshots a [View] (any card, layout, or custom view) onto the display.
     * Laid-out views are rendered at their own size and scaled with the standard
     * fit/padding rules; views that were never laid out are measured into an exact
     * 576x136 surface and drawn 1:1.
     */
    public fun fromView(
        view: View,
        options: BmpSendOptions = BmpSendOptions(),
    ): ByteArray {
        if (view.width <= 0 || view.height <= 0) {
            val target = newCanvas()
            val canvas = Canvas(target)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(G1Bmp.G1_BMP_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(G1Bmp.G1_BMP_HEIGHT, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            view.draw(canvas)
            return encodeCanvas(target, options)
        }

        val snapshot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val snapshotCanvas = Canvas(snapshot)
        snapshotCanvas.drawColor(android.graphics.Color.BLACK)
        view.draw(snapshotCanvas)
        return fromBitmap(snapshot, options)
    }

    /**
     * Encodes a bitmap that is already exactly 576x136 (e.g. drawn via a canvas lambda)
     * without any additional fit or padding step.
     */
    public fun fromExactBitmap(
        bitmap: Bitmap,
        options: BmpSendOptions = BmpSendOptions(),
    ): ByteArray = encodeCanvas(bitmap, options)

    /** Converts a 576x136 ARGB pixel buffer to a 1-bit G1 BMP. */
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

    private fun newCanvas(): Bitmap =
        Bitmap.createBitmap(G1Bmp.G1_BMP_WIDTH, G1Bmp.G1_BMP_HEIGHT, Bitmap.Config.ARGB_8888)
            .also { it.eraseColor(android.graphics.Color.BLACK) }

    private fun encodeCanvas(canvas: Bitmap, options: BmpSendOptions): ByteArray {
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
}
