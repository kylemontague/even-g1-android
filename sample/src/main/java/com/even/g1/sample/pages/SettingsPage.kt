package com.even.g1.sample.pages

import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import com.even.g1.ArmSide
import com.even.g1.DoubleTapAction
import com.even.g1.HeadUpMode

/** Hardware and dashboard settings, mirroring the web playground's settings panel. */
class SettingsPage : DemoPage {

    override val title = "Settings"

    private var app: DemoApp? = null

    override fun build(app: DemoApp): View {
        this.app = app
        val context = app.context
        val root = verticalStack(context)

        // Brightness ---------------------------------------------------------
        root.addFull(context.demoLabel("Brightness (0-42)", big = true))
        val autoBrightness = context.demoCheck("Auto brightness")
        root.addFull(autoBrightness)
        var brightnessValue = 20
        root.addFull(
            labeledSeekBar(context, "Level", 0, 42, 20) { value ->
                brightnessValue = value
                app.launchSuspend("brightness") {
                    app.client.setBrightness(brightnessValue, autoBrightness.isChecked)
                    app.log("brightness $brightnessValue (auto=${autoBrightness.isChecked})")
                }
            },
        )
        root.addFull(
            context.demoButton("Read brightness") {
                app.launchSuspend("read brightness") {
                    app.client.requestBrightness(ArmSide.RIGHT)
                }
            },
        )

        // Silent mode --------------------------------------------------------
        root.addFull(context.demoLabel("Silent mode", big = true))
        root.row(
            context,
            context.demoButton("Silent on") {
                app.launchSuspend("silent on") { app.client.setSilentMode(true) }
            },
            context.demoButton("Silent off") {
                app.launchSuspend("silent off") { app.client.setSilentMode(false) }
            },
            context.demoButton("Read") {
                app.launchSuspend("read silent") { app.client.requestSilentMode() }
            },
        )

        // Head-up display ----------------------------------------------------
        root.addFull(context.demoLabel("Head-up display", big = true))
        var angleValue = 20
        root.addFull(
            labeledSeekBar(context, "Head-up angle (0-60)", 0, 60, 20) { value ->
                angleValue = value
                app.launchSuspend("head-up angle") {
                    app.client.setHeadUpAngle(angleValue)
                    app.log("head-up angle $angleValue")
                }
            },
        )
        root.row(
            context,
            context.demoButton("Mode: dashboard") {
                app.launchSuspend("headup dashboard") { app.client.setHeadUpMode(HeadUpMode.DASHBOARD) }
            },
            context.demoButton("Mode: none") {
                app.launchSuspend("headup none") { app.client.setHeadUpMode(HeadUpMode.NONE) }
            },
        )

        // Dashboard ----------------------------------------------------------
        root.addFull(context.demoLabel("Dashboard", big = true))
        val dashboardVisible = context.demoCheck("Visible", checked = true)
        root.addFull(dashboardVisible)
        var dashboardPosition = 0
        root.addFull(
            labeledSeekBar(context, "Position (0-8)", 0, 8, 0) { value ->
                dashboardPosition = value
                app.launchSuspend("dashboard visible") {
                    app.client.setDashboardVisible(dashboardVisible.isChecked, dashboardPosition)
                    app.log("dashboard visible=${dashboardVisible.isChecked} pos=$dashboardPosition")
                }
            },
        )
        root.addFull(
            context.demoButton("Sync time & weather") {
                app.launchSuspend("sync time") {
                    app.client.syncTime()
                    app.log("time synced to glasses")
                }
            },
        )

        // Display position ---------------------------------------------------
        root.addFull(context.demoLabel("Display position", big = true))
        var heightValue = 4
        var depthValue = 5
        root.addFull(
            labeledSeekBar(context, "Height (0-8)", 0, 8, 4) { value ->
                heightValue = value
                applyDisplayPosition(heightValue, depthValue)
            },
        )
        root.addFull(
            labeledSeekBar(context, "Depth (1-9)", 1, 9, 5) { value ->
                depthValue = value
                applyDisplayPosition(heightValue, depthValue)
            },
        )
        root.addFull(
            context.demoButton("Read position") {
                app.launchSuspend("read position") { app.client.requestDisplayPosition() }
            },
        )

        // Gestures & sensors --------------------------------------------------
        root.addFull(context.demoLabel("Gestures & sensors", big = true))
        val wearDetection = context.demoCheck("Wear detection", checked = true) { enabled ->
            app.launchSuspend("wear detection") {
                app.client.setWearDetection(enabled)
                app.log("wear detection $enabled")
            }
        }
        val longPress = context.demoCheck("Long-press actions", checked = true) { enabled ->
            app.launchSuspend("long press") {
                app.client.setLongPressEnabled(enabled)
                app.log("long press $enabled")
            }
        }
        val headUpMic = context.demoCheck("Head-up mic disabled") { disabled ->
            app.launchSuspend("head-up mic") {
                app.client.setHeadUpMicDisabled(disabled)
                app.log("head-up mic disabled=$disabled")
            }
        }
        root.addFull(wearDetection)
        root.addFull(longPress)
        root.addFull(headUpMic)

        val tapAction = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_item,
                DoubleTapAction.values().map { it.name },
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        root.addFull(tapAction)
        root.addFull(
            context.demoButton("Apply double-tap action") {
                app.launchSuspend("double tap action") {
                    val action = DoubleTapAction.values()[tapAction.selectedItemPosition.coerceAtLeast(0)]
                    app.client.setDoubleTapAction(action)
                    app.log("double-tap action ${action.name}")
                }
            },
        )

        // Device queries ------------------------------------------------------
        root.addFull(context.demoLabel("Device queries", big = true))
        root.row(
            context,
            context.demoButton("Sync state") {
                app.launchSuspend("sync state") { app.client.syncState() }
            },
            context.demoButton("System status") {
                app.launchSuspend("system status") { app.client.requestSystemStatus() }
            },
        )
        root.row(
            context,
            context.demoButton("Serial number") {
                app.launchSuspend("serial") { app.client.requestSerialNumber() }
            },
            context.demoButton("Firmware info") {
                app.launchSuspend("device info") { app.client.requestDeviceInfo() }
            },
        )
        root.addFull(context.demoLabel("Replies appear on the Events tab."))
        return pageScrollView(context).apply { addView(root) }
    }

    private fun applyDisplayPosition(height: Int, depth: Int) {
        val app = this.app ?: return
        app.launchSuspend("display position") {
            app.client.setDisplayPosition(height, depth)
            app.log("display position height=$height depth=$depth")
        }
    }

    /** Horizontal labeled SeekBar that fires once per gesture, on release. */
    private fun labeledSeekBar(
        context: android.content.Context,
        label: String,
        min: Int,
        max: Int,
        initial: Int,
        onCommit: (Int) -> Unit,
    ): View {
        val value = TextView(context).apply {
            textSize = 12f
            text = "$label: $initial"
            setPadding(4, 0, 12, 0)
        }
        val bar = SeekBar(context).apply {
            this.max = max - min
            progress = initial - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    value.text = "$label: ${min + progress}"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    onCommit(min + seekBar.progress)
                }
            })
        }
        val row = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.VERTICAL }
        row.addView(value)
        row.addView(
            bar,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        return row
    }
}
