package com.even.g1.sample.pages

import android.view.View
import android.widget.ScrollView
import android.widget.TextView

/** Rolling event log fed by the client's event flow and every demo action. */
class EventsPage : DemoPage {

    override val title = "Events"

    private var logText: TextView? = null
    private val lines = ArrayDeque<String>()

    override fun build(app: DemoApp): View {
        val context = app.context
        val root = verticalStack(context)
        root.addFull(context.demoLabel("Device events (taps, battery, readbacks) and demo action history."))
        logText = TextView(context).apply {
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.MONOSPACE)
            text = "No events yet."
        }
        val scroller = ScrollView(context).apply { addView(logText) }
        root.addFull(scroller)
        return pageScrollView(context).apply { addView(root) }
    }

    /** Called by MainActivity for every log line (device events + demo actions). */
    fun append(line: String) {
        val stamped = android.text.format.DateFormat.format("HH:mm:ss", java.util.Date()).toString() + "  " + line
        lines.addLast(stamped)
        while (lines.size > MAX_LINES) lines.removeFirst()
        logText?.text = lines.joinToString("\n")
    }

    override fun onHidden() {}

    private companion object {
        const val MAX_LINES = 300
    }
}
