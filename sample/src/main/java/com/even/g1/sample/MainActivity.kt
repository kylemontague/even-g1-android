package com.even.g1.sample

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.even.g1.ArmSide
import com.even.g1.EvenG1Client
import com.even.g1.G1Event
import com.even.g1.G1Notification
import com.even.g1.G1Protocol
import com.even.g1.ScrollingTextOptions
import com.even.g1.TextDisplayMode
import com.even.g1.StaticTextOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : android.app.Activity() {

    private lateinit var client: EvenG1Client
    private lateinit var log: TextView
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        client = EvenG1Client(this, clientScope)
        log = TextView(this).apply {
            setPadding(32, 32, 32, 32)
            setTextIsSelectable(true)
        }

        fun button(label: String, action: () -> Unit) =
            Button(this).apply { text = label; setOnClickListener { action() } }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(button("Request permissions") { requestBlePermissions() })
            addView(button("Pair LEFT arm") { pair(ArmSide.LEFT) })
            addView(button("Pair RIGHT arm") { pair(ArmSide.RIGHT) })
            addView(button("Show static text") {
                runSuspend {
                    client.showStaticText(
                        "Hello from even-g1-android!",
                        StaticTextOptions(mode = TextDisplayMode.STREAMING),
                    )
                }
            })
            addView(button("Show scrolling text") {
                runSuspend {
                    client.showScrollingText(
                        "This teleprompter window scrolls line by line on the G1 display. " +
                            "It streams with the 0x31/0x51 swap just like the web SDK. " +
                            "Each line advances on its own timer while the header counts down.",
                        ScrollingTextOptions(
                            lineIntervalMs = 1400,
                            headerLine = G1Protocol.createCountdownHeader(totalMs = 5 * 60_000),
                        ),
                    )
                }
            })
            addView(button("Send notification") {
                runSuspend {
                    client.sendNotification(G1Notification(title = "Demo", message = "Hello from the Android SDK"))
                }
            })
            addView(button("Request battery") { runSuspend { client.requestBattery() } })
            addView(button("Clear screen") { runSuspend { client.clearScreen() } })
            addView(button("Disconnect") { client.disconnect() })
            addView(
                ScrollView(this@MainActivity).apply { addView(log) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
            )
        }
        setContentView(root)

        activityScope.launch {
            client.events.collect { event -> onEvent(event) }
        }
        activityScope.launch {
            client.connectionState.collect { state ->
                appendLog("connection: ${state.status} (L=${state.leftConnected}, R=${state.rightConnected})")
            }
        }
    }

    private fun onEvent(event: G1Event) {
        when (event) {
            is G1Event.Tap -> appendLog("tap: ${event.side} x${event.count}")
            is G1Event.Battery -> appendLog("battery ${event.side}: ${event.percent}%")
            is G1Event.WearState -> appendLog("wear: ${if (event.worn) "on" else "off"}")
            is G1Event.HeadTilt -> appendLog("head tilt: ${event.direction}")
            is G1Event.LongPressStart -> appendLog("long press start: ${event.side}")
            is G1Event.LongPressEnd -> appendLog("long press end: ${event.side}")
            is G1Event.Ack -> appendLog("ack 0x%02x ok=%s".format(event.opcode, event.ok))
            else -> {}
        }
    }

    private fun pair(side: ArmSide) {
        activityScope.launch {
            runCatching { client.pairArm(side) }
                .onSuccess { appendLog("connected $it arm") }
                .onFailure { appendLog("pair failed: ${it.message}") }
        }
    }

    private fun runSuspend(block: suspend () -> Unit) {
        activityScope.launch {
            runCatching { block() }.onFailure { appendLog("error: ${it.message}") }
        }
    }

    private fun appendLog(line: String) {
        runOnUiThread { log.append(line + "\n") }
    }

    private fun requestBlePermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = permissions.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 1)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        client.disconnect()
        clientScope.cancel()
        activityScope.cancel()
    }
}
