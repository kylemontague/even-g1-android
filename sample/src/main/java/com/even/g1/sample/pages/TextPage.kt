package com.even.g1.sample.pages

import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.even.g1.G1Protocol
import com.even.g1.LiveTextController
import com.even.g1.LiveTextOptions
import com.even.g1.PageController
import com.even.g1.PaginatedTextOptions
import com.even.g1.ScrollController
import com.even.g1.ScrollingTextOptions
import com.even.g1.StaticTextOptions
import com.even.g1.TextDisplayMode

/** Display text strategies: static notices, paged notes, teleprompter, live captions. */
class TextPage : DemoPage {

    override val title = "Text"

    private var app: DemoApp? = null
    private var body: EditText? = null
    private var liveDelta: EditText? = null
    private var pagerInfo: TextView? = null
    private var scrollInfo: TextView? = null
    private var liveInfo: TextView? = null

    private var pager: PageController? = null
    private var scroller: ScrollController? = null
    private var live: LiveTextController? = null

    override fun build(app: DemoApp): View {
        this.app = app
        val context = app.context
        val root = verticalStack(context)

        root.addFull(context.demoLabel("Text content", big = true))
        body = context.demoEdit("Text to display on the glasses", multiline = true)
        body!!.setText(
            "Meeting starts in 5 minutes.\nRoom 4B, third floor.\nCoffee afterwards in the lobby.",
        )
        root.addFull(body!!)

        root.addFull(context.demoLabel("Static & paginated", big = true))
        root.row(
            context,
            context.demoButton("Show static") { showStatic() },
            context.demoButton("Paged (tap = turn)") { showPaginated() },
        )
        pagerInfo = TextView(context).apply { textSize = 12f }
        root.addFull(pagerInfo!!)
        root.row(
            context,
            context.demoButton("< Prev") { app.launchSuspend("prev") { pager?.prev() } },
            context.demoButton("Next >") { app.launchSuspend("next") { pager?.next() } },
            context.demoButton("Close") {
                pager?.destroy()
                pager = null
                pagerInfo?.text = ""
            },
        )

        root.addFull(context.demoLabel("Teleprompter scrolling", big = true))
        val withHeader = context.demoCheck("Countdown header (10 min)", checked = true)
        root.addFull(withHeader)
        root.row(
            context,
            context.demoButton("Start scrolling") { showScrolling(withHeader.isChecked) },
            context.demoButton("Stop & clear") {
                app.launchSuspend("scroll stop") {
                    scroller?.stop(clear = true)
                    scroller = null
                    scrollInfo?.text = ""
                }
            },
        )
        root.row(
            context,
            context.demoButton("Pause") {
                scroller?.pause()
                app.log("scroller paused")
            },
            context.demoButton("Resume") {
                scroller?.resume()
                app.log("scroller resumed")
            },
            context.demoButton("+1 line") {
                app.launchSuspend("jump") {
                    scroller?.jumpToLine((scroller?.currentLineIndex ?: 0) + 1)
                }
            },
        )
        scrollInfo = TextView(context).apply { textSize = 12f }
        root.addFull(scrollInfo!!)

        root.addFull(context.demoLabel("Live captions (0x52 streaming)", big = true))
        liveDelta = context.demoEdit("Text to append...")
        root.addFull(liveDelta!!)
        root.row(
            context,
            context.demoButton("Start live") { startLive() },
            context.demoButton("Append") {
                val delta = liveDelta?.text?.toString().orEmpty()
                if (delta.isNotEmpty()) app.launchSuspend("append") { live?.append(delta) }
            },
        )
        root.row(
            context,
            context.demoButton("Replace") {
                val text = liveDelta?.text?.toString().orEmpty()
                if (text.isNotEmpty()) app.launchSuspend("live update") { live?.update(text) }
            },
            context.demoButton("Stop (clear)") {
                app.launchSuspend("live stop") {
                    live?.stop(clear = true)
                    live = null
                    liveInfo?.text = ""
                }
            },
        )
        liveInfo = TextView(context).apply { textSize = 12f }
        root.addFull(liveInfo!!)

        root.row(
            context,
            context.demoButton("Clear screen") { app.launchSuspend("clear") { app.client.clearScreen() } },
        )

        return pageScrollView(context).apply { addView(root) }
    }

    private fun showStatic() {
        val app = this.app ?: return
        val text = body?.text?.toString().orEmpty()
        app.launchSuspend("static text") {
            stopTransients()
            app.client.showStaticText(text, StaticTextOptions(mode = TextDisplayMode.STATIC))
            app.log("static text shown")
        }
    }

    private fun showPaginated() {
        val app = this.app ?: return
        val text = body?.text?.toString().orEmpty()
        app.launchSuspend("paginated text") {
            stopTransients()
            pager?.destroy()
            pager = app.client.showPaginatedText(text, PaginatedTextOptions(bindTouchNavigation = true))
            pagerInfo?.text = "page 1 / ${pager?.totalPages} — tap temples to turn"
            app.log("paginated text shown")
        }
    }

    private fun showScrolling(withCountdown: Boolean) {
        val app = this.app ?: return
        val text = body?.text?.toString().orEmpty()
        app.launchSuspend("scrolling text") {
            stopTransients()
            val options = ScrollingTextOptions(
                lineIntervalMs = 1500,
                headerLine = if (withCountdown) {
                    G1Protocol.createCountdownHeader(totalMs = 10 * 60_000)
                } else {
                    null
                },
            )
            scroller = app.client.showScrollingText(text, options)
            scrollInfo?.text = "scrolling ${scroller?.totalLines} lines, interval 1.5s"
            app.log("teleprompter started (${scroller?.totalLines} lines)")
        }
    }

    private fun startLive() {
        val app = this.app ?: return
        app.launchSuspend("live text") {
            stopTransients()
            live = app.client.startLiveText("", LiveTextOptions())
            liveInfo?.text = "live session open (0x53 keepalive every 5s)"
            app.log("live text session started")
        }
    }

    private suspend fun stopTransients() {
        pager?.destroy()
        pager = null
        scroller?.stop(clear = false)
        scroller = null
        live?.stop(clear = false)
        live = null
        pagerInfo?.text = ""
        scrollInfo?.text = ""
        liveInfo?.text = ""
    }

    override fun onHidden() {
        app?.launchSuspend("cleanup") { stopTransients() }
    }
}
