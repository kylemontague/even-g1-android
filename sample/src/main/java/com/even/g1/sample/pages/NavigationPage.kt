package com.even.g1.sample.pages

import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import com.even.g1.NavigationController
import com.even.g1.NavigationDirection
import com.even.g1.NavigationInfo

/** Turn-by-turn navigation card demo: start, update, arrive, stop. */
class NavigationPage : DemoPage {

    override val title = "Nav"

    private var app: DemoApp? = null
    private var direction: Spinner? = null
    private var distanceEdit: EditText? = null
    private var roadEdit: EditText? = null
    private var timeEdit: EditText? = null
    private var info: TextView? = null
    private var controller: NavigationController? = null

    override fun build(app: DemoApp): View {
        this.app = app
        val context = app.context
        val root = verticalStack(context)

        root.addFull(context.demoLabel("Native turn-by-turn card (0x0A) with map bootstrap and 5s sync keepalive."))

        root.addFull(context.demoLabel("Direction", big = true))
        direction = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_item,
                NavigationDirection.values().map { it.name },
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(NavigationDirection.RIGHT.ordinal)
        }
        root.addFull(direction!!)

        root.addFull(context.demoLabel("Card content", big = true))
        distanceEdit = context.demoEdit("Distance remaining (e.g. 450 m)")
        distanceEdit!!.setText("450 m")
        roadEdit = context.demoEdit("Road name (e.g. Market St)")
        roadEdit!!.setText("Market St")
        timeEdit = context.demoEdit("Time remaining (e.g. 2 min)")
        timeEdit!!.setText("2 min")
        root.addFull(distanceEdit!!)
        root.addFull(roadEdit!!)
        root.addFull(timeEdit!!)

        info = TextView(context).apply { textSize = 12f }
        root.addFull(info!!)

        root.row(
            context,
            context.demoButton("Start") {
                app.launchSuspend("nav start") {
                    controller?.stop()
                    val started = app.client.startNavigation(currentInfo())
                    controller = started
                    info?.text = "Navigation started (keepalive every 5s)"
                    app.log("navigation started")
                }
            },
            context.demoButton("Update") {
                app.launchSuspend("nav update") {
                    val active = controller
                    if (active?.isActive == true) {
                        active.update(currentInfo())
                        info?.text = "Card updated"
                    } else {
                        info?.text = "Not started"
                    }
                }
            },
        )
        root.row(
            context,
            context.demoButton("Arrived") {
                app.launchSuspend("nav arrive") {
                    controller?.arrive()
                    controller = null
                    info?.text = "Arrived prompt sent"
                    app.log("navigation arrived")
                }
            },
            context.demoButton("Stop") {
                app.launchSuspend("nav stop") {
                    controller?.stop()
                    controller = null
                    info?.text = "Navigation stopped"
                    app.log("navigation stopped")
                }
            },
        )
        return pageScrollView(context).apply { addView(root) }
    }

    override fun onHidden() {
        val nav = controller ?: return
        val app = this.app ?: return
        app.launchSuspend("nav cleanup") {
            nav.stop()
        }
        controller = null
        info?.text = ""
    }

    private fun currentInfo(): NavigationInfo = NavigationInfo(
        direction = NavigationDirection.values()[
            direction?.selectedItemPosition?.coerceAtLeast(0) ?: NavigationDirection.RIGHT.ordinal,
        ],
        distanceRemaining = distanceEdit?.text?.toString().orEmpty(),
        roadName = roadEdit?.text?.toString().orEmpty(),
        timeRemaining = timeEdit?.text?.toString().orEmpty(),
    )
}
