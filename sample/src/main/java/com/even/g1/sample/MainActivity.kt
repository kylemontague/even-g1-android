package com.even.g1.sample

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ViewFlipper
import com.even.g1.EvenG1Client
import com.even.g1.G1Event
import com.even.g1.sample.pages.ConnectPage
import com.even.g1.sample.pages.DemoApp
import com.even.g1.sample.pages.DemoPage
import com.even.g1.sample.pages.EventsPage
import com.even.g1.sample.pages.ImagePage
import com.even.g1.sample.pages.MicPage
import com.even.g1.sample.pages.NavigationPage
import com.even.g1.sample.pages.NotificationsPage
import com.even.g1.sample.pages.SettingsPage
import com.even.g1.sample.pages.TextPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Tabbed demo utility for the even-g1-android SDK: scan/connect/pair on the Connect
 * tab, then experiment with text, images, notifications, settings, navigation, and
 * the microphone on their own tabs (the web playground is desktop-wide; this splits
 * it across pages for a phone screen).
 */
class MainActivity : android.app.Activity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var client: EvenG1Client
    private lateinit var demoApp: DemoApp
    private lateinit var pages: List<DemoPage>
    private lateinit var eventsPage: EventsPage
    private lateinit var statusHeader: TextView
    private lateinit var flipper: ViewFlipper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        client = EvenG1Client(this, clientScope)
        eventsPage = EventsPage()
        pages = listOf(
            ConnectPage(),
            TextPage(),
            ImagePage(),
            NotificationsPage(),
            SettingsPage(),
            NavigationPage(),
            MicPage(),
            eventsPage,
        )
        demoApp = DemoApp(
            context = this,
            client = client,
            scope = activityScope,
            log = { line -> appendLog(line) },
        )

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        statusHeader = TextView(this).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(24, 20, 24, 12)
        }
        root.addView(statusHeader)

        root.addView(buildTabBar())

        flipper = ViewFlipper(this)
        pages.forEach { page -> flipper.addView(page.build(demoApp)) }
        root.addView(
            flipper,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        setContentView(root)

        activityScope.launch {
            client.connectionState.collect { state ->
                statusHeader.text = "G1 demo — ${state.status} (L=${state.leftConnected}, R=${state.rightConnected})"
            }
        }
        activityScope.launch {
            client.events.collect { event -> logEvent(event) }
        }

        requestRequiredPermissions()
        selectTab(0)
    }

    private fun buildTabBar(): View {
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pages.forEachIndexed { index, page ->
            bar.addView(
                Button(this).apply {
                    text = page.title
                    setAllCaps(false)
                    minWidth = 0
                    minimumWidth = 0
                    setOnClickListener { selectTab(index) }
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(4, 0, 4, 0) },
            )
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }
    }

    private fun selectTab(index: Int) {
        if (flipper.displayedChild == index) return
        pages.getOrNull(flipper.displayedChild)?.onHidden()
        flipper.displayedChild = index
        pages.getOrNull(index)?.onShown()
    }

    private fun logEvent(event: G1Event) {
        when (event) {
            is G1Event.Tap -> appendLog("tap: ${event.side} x${event.count}")
            is G1Event.LongPressStart -> appendLog("long press start: ${event.side}")
            is G1Event.LongPressEnd -> appendLog("long press end: ${event.side}")
            is G1Event.DoubleTapAction -> appendLog("double-tap action: ${event.side}")
            is G1Event.QuickNotePress -> appendLog("quick note pressed: ${event.side} ${event.variant}")
            is G1Event.HeadTilt -> appendLog("head tilt: ${event.direction}")
            is G1Event.WearState -> appendLog("wear: ${if (event.worn) "on" else "off"}")
            is G1Event.Battery -> appendLog("battery ${event.side}: ${event.percent}%")
            is G1Event.SilentMode -> appendLog("silent mode: ${event.enabled}")
            is G1Event.Brightness -> appendLog("brightness: ${event.level}")
            is G1Event.DisplayPosition -> appendLog("display position: ${event.height}, depth ${event.depth}")
            is G1Event.SystemStatus -> appendLog("system status received")
            is G1Event.SerialNumber -> appendLog("serial number received")
            is G1Event.HardwareSetting -> appendLog("hardware setting received")
            is G1Event.Readback -> appendLog("readback received")
            is G1Event.Ack -> appendLog("ack 0x%02x ok=%s".format(event.opcode, event.ok))
            else -> {}
        }
    }

    private fun appendLog(line: String) {
        runOnUiThread { eventsPage.append(line) }
    }

    fun hasRequiredPermissions(): Boolean {
        val permissions = getRequiredPermissions()
        return permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    fun requestRequiredPermissions() {
        val missing = getRequiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), PERMISSION_REQUEST)
        }
    }

    private fun getRequiredPermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_SCAN)
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
            list.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        list.add(Manifest.permission.RECORD_AUDIO)
        return list.toTypedArray()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST) {
            val allGranted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (allGranted) {
                appendLog("All Bluetooth and audio permissions granted.")
            } else {
                appendLog("Warning: Bluetooth or audio permissions denied. Scanning or mic features may fail.")
            }
        }
    }

    override fun onDestroy() {
        pages.forEach { it.onHidden() }
        client.disconnect()
        clientScope.cancel()
        activityScope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val PERMISSION_REQUEST = 1
    }
}
