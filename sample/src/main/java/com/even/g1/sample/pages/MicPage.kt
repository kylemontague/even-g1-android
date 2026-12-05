package com.even.g1.sample.pages

import android.view.View
import android.widget.TextView
import com.even.g1.G1Event
import com.even.g1.MicStreamController

/**
 * Microphone capture: opens the glasses mic (0x0E) and counts inbound LC3 frames (0xF1).
 * Decode the frames to PCM with an Lc3Codec implementation plugged into the SDK.
 */
class MicPage : DemoPage {

    override val title = "Mic"

    private var app: DemoApp? = null
    private var stats: TextView? = null
    private var controller: MicStreamController? = null

    private var packets = 0L
    private var bytes = 0L
    private var gaps = 0L
    private var lastSeq = -1

    override fun build(app: DemoApp): View {
        this.app = app
        val context = app.context
        val root = verticalStack(context)

        root.addFull(context.demoLabel("Opens the glasses microphone and streams raw LC3 frames (16 kHz, 10 ms, 20 bytes each) over 0xF1 notifications."))
        stats = TextView(context).apply { textSize = 12f; text = "Idle" }
        root.addFull(stats!!)

        root.addFull(
            context.demoButton("Start listening") {
                val activity = app.context as? com.even.g1.sample.MainActivity
                if (activity != null && !activity.hasRequiredPermissions()) {
                    app.log("Permissions missing; requesting permissions...")
                    activity.requestRequiredPermissions()
                    return@demoButton
                }
                app.launchSuspend("mic start") {
                    resetCounters()
                    app.client.clearScreen()
                    app.client.showStaticText("Listening...")
                    val mic = app.client.startMicrophone(onData = { chunk -> onAudio(chunk) })
                    controller = mic
                    stats?.text = "Streaming from ${mic.side} arm..."
                    app.log("microphone started (${mic.side})")
                }
            },
        )
        root.addFull(
            context.demoButton("Stop & clear") {
                app.launchSuspend("mic stop") {
                    controller?.stop()
                    controller = null
                    app.client.clearScreen()
                    stats?.text = "Stopped. $statsSummary"
                    app.log("microphone stopped")
                }
            },
        )
        root.addFull(context.demoLabel("Frame data arrives as 100 ms notifications (10 LC3 frames). Lc3StreamDecoder decodes to PCM out of the box via the bundled liblc3; pass a custom Lc3Codec to override."))
        return pageScrollView(context).apply { addView(root) }
    }

    override fun onHidden() {
        val mic = controller ?: return
        val app = this.app ?: return
        app.launchSuspend("mic cleanup") { mic.stop() }
        controller = null
    }

    private fun onAudio(chunk: G1Event.AudioData) {
        packets++
        bytes += chunk.data.size
        if (lastSeq >= 0 && chunk.seq != (lastSeq + 1) % 256) gaps++
        lastSeq = chunk.seq
        stats?.post { stats?.text = statsSummary }
    }

    private fun resetCounters() {
        packets = 0
        bytes = 0
        gaps = 0
        lastSeq = -1
    }

    private val statsSummary: String
        get() = "$packets notifications, $bytes bytes, $gaps seq gaps"
}
