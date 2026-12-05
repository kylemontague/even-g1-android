package com.even.g1.sample.pages

import android.bluetooth.BluetoothManager
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.even.g1.ArmSide
import com.even.g1.G1ScanHit
import com.even.g1.G1Text
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Scan -> connect -> pair flow, mirroring the web SDK playground's
 * "pair left arm / pair right arm" experience but adapted to a phone screen:
 * one scan produces a list of nearby G1 arms, each row pairs with a tap.
 */
class ConnectPage : DemoPage {

    override val title = "Connect"

    private var status: TextView? = null
    private var deviceList: LinearLayout? = null
    private var scanJob: Job? = null
    private val seen = LinkedHashMap<String, G1ScanHit>()

    override fun build(app: DemoApp): View {
        val context = app.context
        val root = verticalStack(context)

        status = TextView(context).apply { textSize = 13f }
        root.addFull(status!!)

        root.row(
            context,
            context.demoButton("Scan") { startScan(app) },
            context.demoButton("Stop") { stopScan() },
        )
        root.row(
            context,
            context.demoButton("Reconnect saved") { reconnectSaved(app) },
            context.demoButton("Disconnect all") {
                stopScan()
                app.client.disconnect()
                app.log("disconnected both arms")
            },
        )
        root.row(
            context,
            context.demoButton("Battery L/R") {
                app.launchSuspend("battery") {
                    app.client.requestBattery(ArmSide.LEFT)
                    app.client.requestBattery(ArmSide.RIGHT)
                }
            },
            context.demoButton("Unpair") {
                app.launchSuspend("unpair") {
                    app.client.unpair()
                    app.log("unpair sent (charging-case sequence needed to re-pair)")
                }
            },
        )

        root.addFull(context.demoLabel("Nearby Even G1 devices", big = true))
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        deviceList = list
        root.addFull(list)

        refreshStatus(app)
        return pageScrollView(context).apply { addView(root) }
    }

    private fun startScan(app: DemoApp) {
        val activity = app.context as? com.even.g1.sample.MainActivity
        if (activity != null && !activity.hasRequiredPermissions()) {
            app.log("Bluetooth permissions missing; requesting permissions...")
            activity.requestRequiredPermissions()
            return
        }
        stopScan()
        seen.clear()
        deviceList?.removeAllViews()
        app.log("scanning for Even G1 devices...")
        scanJob = app.scope.launch {
            try {
                app.client.scan(durationMs = 15_000).collect { hit -> addDevice(app, hit) }
                app.log("scan finished")
            } catch (e: Exception) {
                app.log("scan failed: ${e.message}")
            }
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
    }

    private fun addDevice(app: DemoApp, hit: G1ScanHit) {
        val address = hit.device.address ?: return
        if (seen.containsKey(address)) return
        seen[address] = hit

        val context = app.context
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val side = hit.detectedSide
        val info = TextView(context).apply {
            text = buildString {
                append(hit.name ?: "(unnamed)")
                if (side != null) append("  [${if (side == ArmSide.LEFT) "LEFT" else "RIGHT"}]")
                append("\n")
                append(address)
            }
            textSize = 12f
            setPadding(0, 8, 8, 8)
        }
        row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            context.demoButton("Pair") { pair(app, hit) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        deviceList?.addView(row)
        app.log("found ${hit.name}")
    }

    private fun pair(app: DemoApp, hit: G1ScanHit) {
        stopScan()
        val side = hit.detectedSide ?: fallbackSide(app)
        app.log("pairing ${hit.name ?: hit.device.address} as $side...")
        app.launchSuspend("pair") {
            val ok = app.client.connect(side, hit.device)
            app.log(if (ok) "connected $side arm" else "connect failed for $side arm")
            refreshStatus(app)
        }
    }

    private fun fallbackSide(app: DemoApp): ArmSide =
        if (!app.client.connectionState.value.leftConnected) ArmSide.LEFT else ArmSide.RIGHT

    /** Reconnects to previously bonded G1 arms without a scan (like web `reconnect()`). */
    private fun reconnectSaved(app: DemoApp) {
        val manager = app.context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val bonded = manager.adapter?.bondedDevices.orEmpty()
            .filter { G1Text.isEvenG1DeviceName(it.name) }
        if (bonded.isEmpty()) {
            app.log("no saved G1 devices bonded; use Scan instead")
            return
        }
        app.log("reconnecting ${bonded.size} saved arm(s)...")
        for (device in bonded) {
            val side = G1Text.detectSideFromName(device.name) ?: continue
            app.launchSuspend("reconnect") {
                val ok = app.client.connect(side, device)
                app.log(if (ok) "reconnected $side arm" else "reconnect failed for $side arm")
                refreshStatus(app)
            }
        }
    }

    private fun refreshStatus(app: DemoApp) {
        val state = app.client.connectionState.value
        status?.text = "Left: ${if (state.leftConnected) "connected" else "-"}   " +
            "Right: ${if (state.rightConnected) "connected" else "-"}   (${state.status})"
    }

    override fun onShown() {}

    override fun onHidden() {
        stopScan()
    }
}
