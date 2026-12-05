package com.even.g1.sample.pages

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.even.g1.BitmapAnimationController
import com.even.g1.BitmapAnimationFrame
import com.even.g1.BitmapAnimationOptions
import com.even.g1.BmpImageSource
import com.even.g1.BmpSendOptions
import com.even.g1.sample.R

/** 576x136 monochrome bitmap streaming, mirroring the web playground's image test. */
class ImagePage : DemoPage {

    override val title = "Image"

    private var app: DemoApp? = null
    private var preview: ImageView? = null
    private var info: TextView? = null
    private var dither: android.widget.CheckBox? = null
    private var invert: android.widget.CheckBox? = null
    private var currentBitmap: Bitmap? = null
    private var animation: BitmapAnimationController? = null
    private var animInfo: TextView? = null

    override fun build(app: DemoApp): View {
        this.app = app
        val context = app.context
        val root = verticalStack(context)

        root.addFull(context.demoLabel("Draw onto a 576x136 canvas and stream it to both lenses as BMP packets."))
        preview = ImageView(context).apply {
            setBackgroundColor(Color.BLACK)
            adjustViewBounds = true
            setPadding(8, 8, 8, 8)
        }
        root.addFull(preview!!)
        info = TextView(context).apply { textSize = 12f }
        root.addFull(info!!)

        root.row(
            context,
            context.demoButton("Render demo") {
                show(renderDemo(), "demo image rendered")
            },
            context.demoButton("Render chart") {
                show(renderChart(), "bar chart rendered")
            },
        )

        dither = context.demoCheck("Dither", checked = true)
        invert = context.demoCheck("Invert")
        root.row(context, dither!!, invert!!)

        root.addFull(context.demoButton("Send to glasses") { send() })
        root.addFull(
            context.demoButton("Send app icon (resource)") {
                app.launchSuspend("send resource") {
                    app.client.showBitmap(R.drawable.demo_logo)
                    app.log("drawable resource streamed to both arms")
                }
            },
        )
        root.addFull(context.demoLabel("Bitmap animation (e-ink style frames to both arms)", big = true))
        animInfo = TextView(context).apply { textSize = 12f }
        root.addFull(animInfo!!)
        root.row(
            context,
            context.demoButton("Play chords") { playAnimation() },
            context.demoButton("Next frame") {
                app.launchSuspend("anim next") { animation?.next() }
            },
        )
        root.row(
            context,
            context.demoButton("Pause") { animation?.pause() },
            context.demoButton("Resume") { animation?.resume() },
            context.demoButton("Stop") {
                app.launchSuspend("anim stop") {
                    animation?.stop(clear = true)
                    animation = null
                    animInfo?.text = ""
                }
            },
        )

        root.addFull(
            context.demoButton("Clear screen") {
                app.launchSuspend("clear") {
                    app.client.clearScreen()
                    app.log("screen cleared")
                }
            },
        )
        root.addFull(context.demoLabel("Dither smooths photos on the mono display; invert flips black/white for dark backgrounds."))
        return pageScrollView(context).apply { addView(root) }
    }

    private fun playAnimation() {
        val app = this.app ?: return
        app.launchSuspend("animation") {
            val chords = listOf("G", "Am", "F", "C")
            animation = app.client.startBitmapAnimation(
                chords.map { chord ->
                    BitmapAnimationFrame(
                        image = BmpImageSource.OfCanvas { canvas -> drawChord(canvas, chord) },
                        label = chord,
                    )
                },
                BitmapAnimationOptions(
                    frameDurationMs = 900,
                    loop = true,
                    onFrame = { info ->
                        animInfo?.post { animInfo?.text = "frame ${info.index + 1}/${info.total}: ${info.label}" }
                    },
                ),
            )
            app.log("bitmap animation playing (looping chord sequence)")
        }
    }

    private fun drawChord(canvas: Canvas, chord: String) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 96f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText(chord, 288f, 110f, paint)
    }

    private fun show(bitmap: Bitmap, message: String) {
        currentBitmap = bitmap
        preview?.setImageBitmap(bitmap)
        info?.text = message
    }

    private fun send() {
        val app = this.app ?: return
        val bitmap = currentBitmap ?: renderDemo().also { show(it, "demo image rendered") }
        val dithering = dither?.isChecked ?: true
        val inverted = invert?.isChecked ?: false
        app.launchSuspend("send bitmap") {
            app.client.showBitmap(
                bitmap,
                BmpSendOptions(
                    dither = dithering,
                    invert = inverted,
                    onProgress = { progress ->
                        info?.text = "${progress.side}: ${progress.sentPackets}/${progress.totalPackets} packets (${progress.percent}%)"
                    },
                ),
            )
            app.log("bitmap streamed to both arms")
        }
    }

    private fun renderDemo(): Bitmap {
        val bitmap = Bitmap.createBitmap(576, 136, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)

        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 42f
            isFakeBoldText = true
        }
        canvas.drawText("even-g1-android", 24f, 58f, title)

        val subtitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f
        }
        canvas.drawText("576 x 136 monochrome", 24f, 94f, subtitle)
        canvas.drawText("BMP streaming demo", 24f, 122f, subtitle)

        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        canvas.drawCircle(500f, 68f, 44f, ring)
        canvas.drawLine(456f, 68f, 544f, 68f, ring)
        canvas.drawLine(500f, 24f, 500f, 112f, ring)
        return bitmap
    }

    private fun renderChart(): Bitmap {
        val bitmap = Bitmap.createBitmap(576, 136, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)

        val bar = Paint().apply { color = Color.WHITE }
        val values = intArrayOf(30, 55, 80, 45, 95, 60, 110, 75)
        values.forEachIndexed { index, value ->
            val left = (30 + index * 66).toFloat()
            canvas.drawRect(left, (136 - value).toFloat(), left + 40f, 136f, bar)
        }

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f
        }
        canvas.drawText("Signal levels", 24f, 26f, label)
        return bitmap
    }
}
