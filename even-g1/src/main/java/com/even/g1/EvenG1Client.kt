package com.even.g1

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.View
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kotlin port of `EvenG1Client` from `even-g1-web`.
 *
 * Orchestrates dual-arm Nordic UART BLE connections to Even Realities G1 glasses:
 * left-first ACK sequencing, 8-second keepalive heartbeats, UTF-8-safe multi-packet
 * framing, 576x136 1-bit BMP streaming, microphone LC3 audio frames, and
 * TouchBar/sensor decoding — as a coroutine-based Android API.
 */
public class EvenG1Client(
    private val context: Context,
    internal val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    public val options: Options = Options(),
) : G1Arm.Listener {

    public data class Options(
        /** `true` to write GATT packets with response. Default `false` (write-without-response). */
        val writeWithResponse: Boolean = false,
        /** GATT connect/discover timeout in milliseconds. */
        val connectTimeoutMs: Long = 30_000,
        /** Sync local date/time (`0x06`) automatically on connect. */
        val autoSyncTime: Boolean = true,
    )

    private val arms = ConcurrentHashMap<ArmSide, G1Arm>()
    private val txMutex = Mutex()

    private val _events = MutableSharedFlow<G1Event>(extraBufferCapacity = 256, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private val _rawPackets = MutableSharedFlow<G1RawPacket>(extraBufferCapacity = 256, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private val _connectionState = MutableStateFlow(G1ConnectionState.DISCONNECTED)
    private val _micAudio = MutableSharedFlow<G1Event.AudioData>(extraBufferCapacity = 256, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)

    /** High-level events: taps, head tilt, wear state, battery, ACKs, mic audio, ... */
    public val events: SharedFlow<G1Event> = _events.asSharedFlow()

    /** Raw inbound NUS notifications, for protocol-level observers. */
    public val rawPackets: SharedFlow<G1RawPacket> = _rawPackets.asSharedFlow()

    /** Dual-arm connection state. */
    public val connectionState: StateFlow<G1ConnectionState> = _connectionState.asStateFlow()

    private val _deviceState = MutableStateFlow(G1DeviceState.UNKNOWN)
    private val _connectedSides = MutableStateFlow<Set<ArmSide>>(emptySet())

    /** Which arms currently have an initialized GATT connection. */
    public val connectedSides: StateFlow<Set<ArmSide>> = _connectedSides.asStateFlow()

    /**
     * Observable hardware state (battery, silent mode, brightness, wear, charging,
     * display position) aggregated from device reports; populate with `syncState()`.
     */
    public val deviceState: StateFlow<G1DeviceState> = _deviceState.asStateFlow()

    /** Inbound LC3 microphone audio frames while a mic session is active. */
    public val micAudio: SharedFlow<G1Event.AudioData> = _micAudio.asSharedFlow()

    private val ackWaiters = ConcurrentHashMap<ArmSide, AckWaiter>()

    private val textSeq = AtomicInteger(0)
    private val liveTextSeq = AtomicInteger(0)
    private val liveKeepaliveSeq = AtomicInteger(0)
    private val notifySeq = AtomicInteger(0)
    private val settingsSeq = AtomicInteger(0)
    private val timeSeq = AtomicInteger(0)
    private val navSeq = AtomicInteger(0x40)
    private val teleprompterSeq = AtomicInteger(0)
    private val teleprompterSyncSeq = AtomicInteger(0)
    private val heartbeatSeq = AtomicInteger(0)

    private var heartbeatJob: Job? = null
    private var activeDisplayCleanup: (() -> Unit)? = null
    private var activeMicSide: ArmSide? = null
    private var micActive: Boolean = false

    public constructor(context: Context, writeWithResponse: Boolean) : this(
        context,
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        Options(writeWithResponse = writeWithResponse),
    )

    // ------------------------------------------------------------------
    // Scanning & pairing
    // ------------------------------------------------------------------

    /**
     * Scans for nearby Even G1 devices. Requires `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`
     * (API 31+) or `ACCESS_FINE_LOCATION` (API <= 30) to be granted by the host app.
     */
    @SuppressLint("MissingPermission")
    public fun scan(durationMs: Long = 10_000): Flow<G1ScanHit> = callbackFlow {
        if (!hasScanPermission()) {
            close(SecurityException("Bluetooth scan permission not granted (BLUETOOTH_SCAN / ACCESS_FINE_LOCATION)."))
            return@callbackFlow
        }
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = btManager.adapter
        if (adapter == null || !adapter.isEnabled) {
            close(IllegalStateException("Bluetooth adapter is off or unavailable."))
            return@callbackFlow
        }
        val scanner = adapter.bluetoothLeScanner ?: run {
            close(IllegalStateException("BLE scanner unavailable."))
            return@callbackFlow
        }

        launch {
            delay(durationMs)
            close()
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.device?.name ?: result.scanRecord?.deviceName
                if (G1Text.isEvenG1DeviceName(name)) {
                    trySend(G1ScanHit(result.device, name, G1Text.detectSideFromName(name)))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("BLE scan failed with error code $errorCode."))
            }
        }
        scanner.startScan(callback)
        awaitClose {
            try {
                scanner.stopScan(callback)
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Scans for nearby G1 glasses and connects the arm matching [expectedSide].
     * Mirrors the Web Bluetooth `pairArm()` flow; the Android host app must hold
     * the required BLUETOOTH_CONNECT / SCAN permissions before calling.
     */
    public suspend fun pairArm(expectedSide: ArmSide, scanTimeoutMs: Long = 10_000): ArmSide {
        val hit = withTimeoutOrNull(scanTimeoutMs) {
            scan(scanTimeoutMs).firstOrNull { hit -> hit.detectedSide == expectedSide }
        } ?: withTimeoutOrNull(scanTimeoutMs) {
            scan(scanTimeoutMs).firstOrNull()
        } ?: throw IllegalStateException("No Even G1 device found within ${scanTimeoutMs}ms.")

        val side = hit.detectedSide ?: expectedSide
        val connected = connect(side, hit.device)
        if (!connected) throw IllegalStateException("Failed to connect ${hit.name ?: hit.device.address}.")
        return side
    }

    /**
     * Connects a specific [BluetoothDevice] as the given arm. The device must expose
     * the Nordic UART Service. Returns `true` when the arm is attached and initialized.
     */
    public suspend fun connect(side: ArmSide, device: BluetoothDevice): Boolean {
        detachArm(side)
        val timeoutMs = options.connectTimeoutMs

        var arm = G1Arm(side, device, options.writeWithResponse, context, scope, this)
        var ok = arm.connect(timeoutMs)
        if (!ok) {
            arm.disconnect()
            delay(250)
            arm = G1Arm(side, device, options.writeWithResponse, context, scope, this)
            ok = arm.connect(timeoutMs)
        }
        if (!ok) return false
        attachArm(side, arm)

        if (options.autoSyncTime) {
            val seq = timeSeq.incrementAndGet() and 0xff
            arms[side]?.enqueueWrite(G1Protocol.buildDashboardTimeSyncPacket(DashboardSyncOptions(dateMs = System.currentTimeMillis()), seq))
        }
        ensureHeartbeat()
        updateConnectionState()
        return true
    }

    private fun attachArm(side: ArmSide, arm: G1Arm) {
        arms[side] = arm
    }

    /** Disconnects both arms and stops the keepalive heartbeat and any active session. */
    public fun disconnect() {
        clearActiveDisplay()
        micActive = false
        activeMicSide = null
        stopHeartbeat()
        for (side in listOf(ArmSide.LEFT, ArmSide.RIGHT)) {
            detachArm(side)
        }
        updateConnectionState()
    }

    // ------------------------------------------------------------------
    // G1Arm.Listener
    // ------------------------------------------------------------------

    override fun onInbound(side: ArmSide, bytes: ByteArray) {
        val opcode = if (bytes.isEmpty()) 0 else bytes[0].toInt() and 0xff
        _rawPackets.tryEmit(G1RawPacket(side, opcode, bytes.copyOf()))

        val decoded = InboundDecoder.decode(side, bytes) ?: return

        observeDeviceState(decoded)

        when (decoded) {
            is G1Event.Ack -> {
                val waiter = ackWaiters[side]
                if (waiter != null && waiter.opcode == decoded.opcode) {
                    ackWaiters.remove(side)
                    waiter.deferred.complete(Unit)
                }
                _events.tryEmit(decoded)
            }

            is G1Event.AudioData -> {
                if (micActive) _micAudio.tryEmit(decoded)
                _events.tryEmit(decoded)
            }

            else -> _events.tryEmit(decoded)
        }
    }

    override fun onDisconnected(side: ArmSide) {
        detachArm(side)
        updateConnectionState()
    }

    private fun observeDeviceState(event: G1Event) {
        _deviceState.update { current ->
            when (event) {
                is G1Event.Battery ->
                    if (event.side == ArmSide.LEFT) current.copy(leftBattery = event.percent)
                    else current.copy(rightBattery = event.percent)

                is G1Event.SilentMode -> current.copy(silentMode = event.enabled)
                is G1Event.Brightness -> current.copy(brightness = event.level, brightnessAuto = event.auto)
                is G1Event.WearState -> current.copy(worn = event.worn)
                is G1Event.ChargingState -> current.copy(charging = event.charging)
                is G1Event.CaseState -> current.copy(docked = event.docked)
                is G1Event.DisplayPosition -> current.copy(displayHeight = event.height, displayDepth = event.depth)
                else -> current
            }
        }
    }

    // ------------------------------------------------------------------
    // Text display strategies
    // ------------------------------------------------------------------

    /** Shows a static notice (single screen, truncated to 1 page). */
    public suspend fun showStaticText(text: String, options: StaticTextOptions = StaticTextOptions()) {
        clearActiveDisplay()
        val page = G1Text.paginateLines(G1Text.wrapLines(text, options.charsPerLine), options.linesPerPage).first()
        sendTextPage(page, options.mode, 1, 1)
    }

    /**
     * Wraps long text into pages, displays page 1, and returns a [PageController].
     * When `bindTouchNavigation` is true, left/right single taps turn pages.
     */
    public suspend fun showPaginatedText(
        text: String,
        options: PaginatedTextOptions = PaginatedTextOptions(),
    ): PageController {
        clearActiveDisplay()
        val pages = G1Text.paginateLines(G1Text.wrapLines(text, options.charsPerLine), options.linesPerPage)
        val mode = if (options.bindTouchNavigation) TextDisplayMode.INTERACTIVE else TextDisplayMode.STATIC
        val controller = PageController(this, pages, mode, options.charsPerLine, options.linesPerPage)
        controller.render(0)
        if (options.bindTouchNavigation) controller.bindTouchNavigation()
        setActiveDisplayCleanup { controller.destroy() }
        return controller
    }

    /**
     * Teleprompter-style scrolling: shifts a 5-line sliding window down by 1 line
     * per interval, with an optional fixed header line.
     */
    public suspend fun showScrollingText(
        text: String,
        options: ScrollingTextOptions = ScrollingTextOptions(),
    ): ScrollController {
        clearActiveDisplay()
        val controller = ScrollController(this, text, options)
        controller.start()
        setActiveDisplayCleanup { controller.internalStop() }
        return controller
    }

    /** Starts the G1 firmware's native Teleprompter UI (`0x09` / `0x25 sub 0x04`). */
    public suspend fun startTeleprompter(
        text: String,
        options: NativeTeleprompterOptions = NativeTeleprompterOptions(),
    ): TeleprompterController {
        clearActiveDisplay()
        val controller = TeleprompterController(this, text, options)
        controller.start()
        setActiveDisplayCleanup { controller.internalStop() }
        return controller
    }

    /**
     * Opens the firmware's native low-flicker live-streaming text channel (`0x52` / `0x53`)
     * for real-time captions and streaming AI replies.
     */
    public suspend fun startLiveText(
        initialText: String = "",
        options: LiveTextOptions = LiveTextOptions(),
    ): LiveTextController {
        clearActiveDisplay()
        val controller = LiveTextController(this, initialText, options)
        controller.start()
        setActiveDisplayCleanup { controller.internalStop() }
        return controller
    }

    public suspend fun clearScreen() {
        clearActiveDisplay()
        sendBothArms(G1Protocol.buildClearPacket())
    }

    // ------------------------------------------------------------------
    // Bitmaps
    // ------------------------------------------------------------------

    /** Streams a raw 576x136 1-bit BMP to both arms (`0x15` -> `0x20` -> `0x16` CRC32). */
    public suspend fun showBitmap(bmp: ByteArray, options: BmpSendOptions = BmpSendOptions()) {
        sendBmpBytes(bmp, options)
    }

    /**
     * Converts a [Bitmap] to a 576x136 1-bit BMP (encoded off the main thread) and
     * streams it to both arms.
     */
    public suspend fun showBitmap(bitmap: Bitmap, options: BmpSendOptions = BmpSendOptions()) {
        sendBmpBytes(encodeBmp { G1BmpImages.fromBitmap(bitmap, options) }, options)
    }

    /** Converts a 576x136 ARGB pixel buffer to a 1-bit BMP and streams it to both arms. */
    public suspend fun showBitmap(pixels: IntArray, options: BmpSendOptions = BmpSendOptions()) {
        sendBmpBytes(encodeBmp { G1BmpImages.fromPixels(pixels, options) }, options)
    }

    /**
     * Loads a drawable resource (`R.drawable.*`, vector drawables included), converts
     * it to a 1-bit BMP, and streams it to both arms.
     */
    public suspend fun showBitmap(@DrawableRes resId: Int, options: BmpSendOptions = BmpSendOptions()) {
        sendBmpBytes(encodeBmp { G1BmpImages.fromResource(context, resId, options) }, options)
    }

    /** Renders any [Drawable] (vector, layer-list, adaptive icon, ...) and streams it to both arms. */
    public suspend fun showBitmap(drawable: Drawable, options: BmpSendOptions = BmpSendOptions()) {
        sendBmpBytes(encodeBmp { G1BmpImages.fromDrawable(drawable, options) }, options)
    }

    /** Decodes an image [Uri] with downsampling, converts it, and streams it to both arms. */
    public suspend fun showBitmap(uri: Uri, options: BmpSendOptions = BmpSendOptions()) {
        sendBmpBytes(encodeBmp { G1BmpImages.fromUri(context, uri, options) }, options)
    }

    /** Snapshots a [View] (any card or layout) and streams it to both arms. */
    public suspend fun showBitmap(view: View, options: BmpSendOptions = BmpSendOptions()) {
        sendBmpBytes(encodeBmp { G1BmpImages.fromView(view, options) }, options)
    }

    /**
     * Draws directly onto a ready 576x136 [Canvas] (encoding and streaming handled by
     * the SDK, off the main thread) and streams the result to both arms.
     */
    public suspend fun showCanvas(options: BmpSendOptions = BmpSendOptions(), draw: (Canvas) -> Unit) {
        sendBmpBytes(
            encodeBmp {
                val bitmap = Bitmap.createBitmap(G1Bmp.G1_BMP_WIDTH, G1Bmp.G1_BMP_HEIGHT, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.BLACK)
                draw(Canvas(bitmap))
                G1BmpImages.fromExactBitmap(bitmap, options)
            },
            options,
        )
    }

    /** Runs BMP conversion (dithering over 78k pixels) on a background dispatcher. */
    private suspend fun <T> encodeBmp(block: () -> T): T = withContext(Dispatchers.Default) { block() }

    private suspend fun sendBmpBytes(bmp: ByteArray, options: BmpSendOptions) {
        clearActiveDisplay()
        streamBmpPackets(G1Bmp.buildBmpPackets(bmp), options.packetDelayMs, options.onProgress)
    }

    /**
     * Streams prebuilt `0x15` data, `0x20` end, and `0x16` CRC packets to the
     * connected arms. Each arm keeps a strictly sequential write loop (one
     * in-flight GATT operation per connection); the two arms stream concurrently
     * so binocular frames land roughly twice as fast. Does not touch the active
     * display slot, so bitmap animations can stream frames back-to-back.
     */
    internal suspend fun streamBmpPackets(
        packets: G1Bmp.BmpPackets,
        packetDelayMs: Long,
        onProgress: ((BmpProgress) -> Unit)?,
    ) {
        val packetDelay = packetDelayMs.coerceIn(0, 100)

        // Both arms receive identical packets: stream them concurrently (each with its
        // own ACK wait) instead of left-then-right, roughly halving transfer time.
        enqueueTx {
            coroutineScope {
                for (side in listOf(ArmSide.LEFT, ArmSide.RIGHT)) {
                    val arm = arms[side] ?: continue
                    launch {
                        arm.setConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                        try {
                            for (i in packets.dataPackets.indices) {
                                arm.enqueueWrite(packets.dataPackets[i])
                                onProgress?.invoke(
                                    BmpProgress(
                                        side,
                                        sentPackets = i + 1,
                                        totalPackets = packets.dataPackets.size,
                                        percent = ((i + 1) * 100 / packets.dataPackets.size),
                                    ),
                                )
                                if (packetDelay > 0) delay(packetDelay)
                            }

                            val endAck = registerAck(side, Opcodes.BMP_END, 3000)
                            arm.enqueueWrite(packets.endPacket)
                            endAck.await()

                            val crcAck = registerAck(side, Opcodes.BMP_CRC, 2000)
                            arm.enqueueWrite(packets.crcPacket)
                            crcAck.await()
                        } finally {
                            arm.setConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                        }
                    }
                }
            }
        }
    }

    /**
     * Experimental: plays a sequence of bitmap frames on the display, e-ink style.
     * Frames are encoded and packetised up-front; each frame is streamed, held on
     * screen for its duration, then the next frame streams. Supports pause/resume,
     * stepping, jumping, looping, and live frame replacement (`setFrames`) for
     * song-synced sequences such as chords. See [BitmapAnimationController].
     */
    public suspend fun startBitmapAnimation(
        frames: List<BitmapAnimationFrame>,
        options: BitmapAnimationOptions = BitmapAnimationOptions(),
    ): BitmapAnimationController {
        clearActiveDisplay()
        require(frames.isNotEmpty()) { "startBitmapAnimation requires at least one frame" }
        val controller = BitmapAnimationController(this, frames, options) { source ->
            encodeBmp { encodeAnimationSource(source, options.imageOptions) }
        }
        controller.start()
        if (controller.frameCount > 0) {
            setActiveDisplayCleanup { controller.internalStop() }
        }
        return controller
    }

    /** Encodes one animation frame image into G1 BMP bytes (see [G1BmpImages]). */
    private fun encodeAnimationSource(source: BmpImageSource, options: BmpSendOptions): ByteArray = when (source) {
        is BmpImageSource.RawBmp -> source.bmp
        is BmpImageSource.OfBitmap -> G1BmpImages.fromBitmap(source.bitmap, options)
        is BmpImageSource.OfPixels -> G1BmpImages.fromPixels(source.pixels, options)
        is BmpImageSource.OfResource -> G1BmpImages.fromResource(context, source.resId, options)
        is BmpImageSource.OfDrawable -> G1BmpImages.fromDrawable(source.drawable, options)
        is BmpImageSource.OfUri -> G1BmpImages.fromUri(context, source.uri, options)
        is BmpImageSource.OfView -> G1BmpImages.fromView(source.view, options)
        is BmpImageSource.OfCanvas -> {
            val bitmap = Bitmap.createBitmap(G1Bmp.G1_BMP_WIDTH, G1Bmp.G1_BMP_HEIGHT, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.BLACK)
            source.draw(Canvas(bitmap))
            G1BmpImages.fromExactBitmap(bitmap, options)
        }
    }

    // ------------------------------------------------------------------
    // Notifications & quick notes
    // ------------------------------------------------------------------

    /** Sends a native NCS-formatted notification card (`0x4B`). */
    public suspend fun sendNotification(notification: G1Notification) {
        val seq = notifySeq.incrementAndGet() and 0xff
        val packets = G1Protocol.buildNotificationPackets(notification, seq)
        enqueueTx {
            for (packet in packets) {
                sendBothArms(packet, waitForLeftAck = true)
            }
        }
    }

    /** Updates the glasses' app notification whitelist (`0x04`). */
    public suspend fun setNotificationWhitelist(apps: List<AppWhitelistEntry>) {
        val packets = G1Protocol.buildWhitelistPackets(apps)
        enqueueTx {
            for (packet in packets) {
                sendBothArms(packet, waitForLeftAck = true)
            }
        }
    }

    public suspend fun setNotificationAutoDisplay(mode: Int, staySeconds: Int = 5) {
        sendBoth(G1Protocol.buildNotificationAutoDisplayPacket(mode, staySeconds))
    }

    /** Sets or cancels a persistent Quick Note (`0x1E`) in slot `1..4`. */
    public suspend fun setQuickNote(slot: Int, title: String, text: String) {
        sendBoth(G1Protocol.buildQuickNoteAddPacket(slot, title, text))
    }

    /** Deletes a persistent Quick Note (`0x1E`) in slot `1..4`. */
    public suspend fun deleteQuickNote(slot: Int) {
        sendBoth(G1Protocol.buildQuickNoteDeletePacket(slot))
    }

    // ------------------------------------------------------------------
    // Device settings
    // ------------------------------------------------------------------

    /** Sets display brightness (0-42) or enables auto-brightness (right arm command). */
    public suspend fun setBrightness(level: Int, auto: Boolean = false) {
        writeArm(ArmSide.RIGHT, G1Protocol.buildBrightnessPacket(level, auto))
    }

    public suspend fun setSilentMode(enabled: Boolean) {
        sendBoth(G1Protocol.buildSilentModePacket(enabled))
    }

    public suspend fun setHeadUpAngle(angle: Int) {
        sendBoth(G1Protocol.buildHeadUpAnglePacket(angle))
    }

    public suspend fun setHeadUpMode(mode: HeadUpMode) {
        sendBoth(G1Protocol.buildHeadUpModePacket(mode))
    }

    public suspend fun setDoubleTapAction(action: DoubleTapAction) {
        val seq = settingsSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildDoubleTapActionPacket(action, seq))
    }

    public suspend fun setWearDetection(enabled: Boolean) {
        sendBoth(G1Protocol.buildWearDetectionPacket(enabled))
    }

    public suspend fun setLongPressEnabled(enabled: Boolean) {
        val seq = settingsSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildLongPressEnablePacket(enabled, seq))
    }

    public suspend fun setHeadUpMicDisabled(disabled: Boolean) {
        val seq = settingsSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildHeadUpMicDisablePacket(disabled, seq))
    }

    public suspend fun setHardwareCountdown(seconds: Long, enabled: Boolean = true) {
        sendBoth(G1Protocol.buildHardwareCountdownPacket(seconds, enabled))
    }

    /** Shows or hides the G1 dashboard at position `0..8` (`0x26 0x07`). */
    public suspend fun setDashboardVisible(visible: Boolean, position: Int = 0) {
        val seq = settingsSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildDashboardVisibilityPacket(visible, position, seq))
    }

    /** Syncs local clock, timezone, weather icon, and temperature to the dashboard (`0x06`). */
    public suspend fun syncDashboard(options: DashboardSyncOptions = DashboardSyncOptions()) {
        val seq = timeSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildDashboardTimeSyncPacket(options, seq))
    }

    /** Synchronizes the glasses' local date and time (`0x06 0x16`). */
    public suspend fun syncTime(
        dateMs: Long = System.currentTimeMillis(),
        options: DashboardSyncOptions = DashboardSyncOptions(),
    ) {
        syncDashboard(options.copy(dateMs = dateMs))
    }

    /** Adjusts virtual display height (`0..8`) and depth (`1..9`) with preview -> commit. */
    public suspend fun setDisplayPosition(height: Int, depth: Int, commitDelayMs: Long = 350) {
        val safeDelay = commitDelayMs.coerceIn(0, 5000)
        val previewSeq = settingsSeq.incrementAndGet() and 0xff
        val commitSeq = settingsSeq.incrementAndGet() and 0xff

        enqueueTx {
            sendBothArms(G1Protocol.buildDisplayPositionPacket(height, depth, true, previewSeq))
            if (safeDelay > 0) delay(safeDelay)
            sendBothArms(G1Protocol.buildDisplayPositionPacket(height, depth, false, commitSeq))
        }
    }

    public suspend fun setDashboardSchedule(
        records: List<DashboardScheduleItem>,
        options: DashboardWidgetOptions = DashboardWidgetOptions(),
    ) {
        val seq = timeSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildDashboardSchedulePacket(records, options, seq))
    }

    public suspend fun setDashboardStocks(
        items: List<DashboardStockItem>,
        options: DashboardWidgetOptions = DashboardWidgetOptions(),
    ) {
        val seq = timeSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildDashboardStocksPacket(items, options, seq))
    }

    public suspend fun setDashboardLayout(displayMode: Int, area: Int = 0) {
        val seq = timeSeq.incrementAndGet() and 0xff
        sendBoth(G1Protocol.buildDashboardLayoutPacket(displayMode, area, seq))
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    /** Requests battery percentage; results arrive via [events] as [G1Event.Battery]. */
    public suspend fun requestBattery(side: ArmSide = ArmSide.RIGHT) {
        writeArm(side, G1Protocol.buildBatteryQueryPacket())
    }

    public suspend fun requestSilentMode(side: ArmSide? = null) {
        writeArm(targetSide(side), G1Protocol.buildSilentModeQueryPacket())
    }

    public suspend fun requestBrightness(side: ArmSide = ArmSide.RIGHT) {
        writeArm(side, G1Protocol.buildBrightnessQueryPacket())
    }

    public suspend fun requestDisplayPosition(side: ArmSide = ArmSide.RIGHT) {
        writeArm(side, G1Protocol.buildDisplayPositionQueryPacket())
    }

    public suspend fun requestSystemStatus(side: ArmSide = ArmSide.RIGHT) {
        writeArm(side, G1Protocol.buildSystemStatusQueryPacket())
    }

    public suspend fun requestSerialNumber(
        kind: G1Protocol.SerialKind = G1Protocol.SerialKind.GLASSES,
        side: ArmSide = ArmSide.RIGHT,
    ) {
        writeArm(side, G1Protocol.buildSerialNumberQueryPacket(kind))
    }

    public suspend fun requestDeviceInfo(
        side: ArmSide = ArmSide.RIGHT,
        platform: G1Protocol.Platform = G1Protocol.Platform.ANDROID,
    ) {
        writeArm(side, G1Protocol.buildDeviceInfoQueryPacket(platform))
    }

    public suspend fun requestHardwareSetting(sub: Int, side: ArmSide = ArmSide.RIGHT) {
        writeArm(side, G1Protocol.buildHardwareSettingQueryPacket(sub))
    }

    public suspend fun requestReadback(opcode: Int, side: ArmSide = ArmSide.RIGHT) {
        writeArm(side, G1Protocol.buildReadbackQueryPacket(opcode))
    }

    /** Queries current device state so companion UIs can populate controls from live hardware. */
    public suspend fun syncState(side: ArmSide? = null) {
        val target = targetSide(side)
        enqueueTx {
            val arm = arms[target] ?: return@enqueueTx
            arm.enqueueWrite(G1Protocol.buildBatteryQueryPacket())
            arm.enqueueWrite(G1Protocol.buildSilentModeQueryPacket())
            arm.enqueueWrite(G1Protocol.buildBrightnessQueryPacket())
            arm.enqueueWrite(G1Protocol.buildDisplayPositionQueryPacket())
            arm.enqueueWrite(G1Protocol.buildSystemStatusQueryPacket())
            arm.enqueueWrite(G1Protocol.buildHardwareSettingQueryPacket(HardwareSettingSub.DOUBLE_TAP))
            arm.enqueueWrite(G1Protocol.buildHardwareSettingQueryPacket(HardwareSettingSub.LONG_PRESS_ENABLED))
            arm.enqueueWrite(G1Protocol.buildHardwareSettingQueryPacket(HardwareSettingSub.HEAD_UP_MIC_DISABLED))
        }
    }

    /**
     * Sends Bluetooth unpair (`0x47`) to one or both connected arms and disconnects.
     * Warning: re-pairing after unpair requires the charging-case pairing sequence.
     */
    public suspend fun unpair(side: ArmSide? = null) {
        if (side == null) {
            sendBoth(G1Protocol.buildUnpairPacket())
            disconnect()
            return
        }
        writeArm(side, G1Protocol.buildUnpairPacket())
        detachArm(side)
        if (arms.isEmpty()) stopHeartbeat()
        updateConnectionState()
    }

    // ------------------------------------------------------------------
    // Microphone
    // ------------------------------------------------------------------

    /**
     * Opens the glasses microphone (`0x0E 0x01`) and exposes continuous inbound LC3
     * audio frames (`0xF1`). Frames arrive on the returned controller's `audio` flow
     * and via the optional [onData] callback.
     */
    public suspend fun startMicrophone(
        side: ArmSide? = null,
        onData: ((G1Event.AudioData) -> Unit)? = null,
        onStateChange: ((Boolean) -> Unit)? = null,
    ): MicStreamController {
        val target = targetSide(side)
        clearActiveMic()

        val callbackJob = if (onData != null) {
            _micAudio.onEach { chunk -> onData(chunk) }.launchIn(scope)
        } else {
            null
        }

        try {
            enqueueTx {
                arms[target]?.let { arm ->
                    val ack = registerAck(target, Opcodes.MIC_CONTROL, 1000)
                    arm.enqueueWrite(G1Protocol.buildMicControlPacket(true))
                    ack.await()
                }
            }
        } catch (t: Throwable) {
            callbackJob?.cancel()
            throw t
        }

        micActive = true
        activeMicSide = target
        onStateChange?.invoke(true)

        return MicStreamController(this, target, _micAudio, callbackJob, onStateChange)
    }

    /** Stops microphone streaming (`0x0E 0x00`). */
    public suspend fun stopMicrophone(side: ArmSide? = null) {
        val target = side ?: activeMicSide ?: ArmSide.RIGHT
        micActive = false
        activeMicSide = null
        writeArm(target, G1Protocol.buildMicControlPacket(false))
    }

    internal fun teardownMic() {
        micActive = false
        activeMicSide = null
    }

    // ------------------------------------------------------------------
    // Navigation
    // ------------------------------------------------------------------

    /**
     * Starts a turn-by-turn navigation card session (`0x0A`) with optional blank map
     * bootstrap and SYNC keepalive, returning a [NavigationController].
     */
    public suspend fun startNavigation(
        info: NavigationInfo,
        bootstrapMaps: Boolean = true,
        packetDelayMs: Long = 4,
        syncIntervalMs: Long = 5000,
        miniMapBytes: ByteArray? = null,
        panoramicMapBytes: ByteArray? = null,
    ): NavigationController {
        clearActiveDisplay()
        val controller = NavigationController(this, info, bootstrapMaps, packetDelayMs, syncIntervalMs, miniMapBytes, panoramicMapBytes)
        controller.start()
        setActiveDisplayCleanup { controller.internalStop() }
        return controller
    }

    // ------------------------------------------------------------------
    // Internal transport
    // ------------------------------------------------------------------

    internal fun arm(side: ArmSide): G1Arm? = arms[side]

    /** Builds and sends chunked `0x4E` text packets for a single screen/page. */
    internal suspend fun sendTextPage(
        text: String,
        mode: TextDisplayMode,
        currentPage: Int,
        totalPages: Int,
        concurrent: Boolean = false,
    ) {
        val packets = G1Protocol.buildTextPackets(text, nextTextSeq(), mode, currentPage, totalPages)
        enqueueTx {
            for (packet in packets) {
                if (concurrent) {
                    sendBothArmsConcurrent(packet)
                } else {
                    sendBothArms(packet, waitForLeftAck = true)
                }
            }
        }
    }

    internal suspend fun <T> enqueueTx(block: suspend () -> T): T = txMutex.withLock { block() }

    internal fun nextNavSeq(): Int = navSeq.getAndUpdate { (it + 1) and 0xff }

    internal fun nextTextSeq(): Int = textSeq.getAndUpdate { (it + 1) and 0xff }

    internal fun nextTeleprompterSeq(): Int = teleprompterSeq.getAndUpdate { (it + 1) and 0xff }

    internal fun nextTeleprompterSyncSeq(): Int = teleprompterSyncSeq.getAndUpdate { (it + 1) and 0xff }

    internal fun currentLiveTextSeq(): Int = liveTextSeq.get()

    internal fun setLiveTextSeq(value: Int) {
        liveTextSeq.set(if (value == 0) 1 else value)
    }

    internal fun resetLiveTextSeq() {
        liveTextSeq.set(1)
    }

    internal fun nextLiveKeepaliveSeq(): Int = liveKeepaliveSeq.incrementAndGet() and 0xff

    /** Sends to left first (optional ACK wait), then right. */
    internal suspend fun sendBothArms(packet: ByteArray, waitForLeftAck: Boolean = false) {
        arms[ArmSide.LEFT]?.let { left ->
            val ack = if (waitForLeftAck) registerAck(ArmSide.LEFT, packet[0].toInt() and 0xff, 150) else null
            left.enqueueWrite(packet)
            ack?.await()
        }
        arms[ArmSide.RIGHT]?.enqueueWrite(packet)
    }

    /** Sends a packet to both arms concurrently so binocular updates hit both lenses. */
    internal fun sendBothArmsConcurrent(packet: ByteArray) {
        arms[ArmSide.LEFT]?.enqueueWrite(packet)
        arms[ArmSide.RIGHT]?.enqueueWrite(packet)
    }

    internal suspend fun sendBoth(packet: ByteArray) = enqueueTx { sendBothArms(packet) }

    internal fun writeArm(side: ArmSide, packet: ByteArray) {
        arms[side]?.enqueueWrite(packet)
    }

    internal fun detachArm(side: ArmSide) {
        val waiter = ackWaiters.remove(side)
        waiter?.deferred?.complete(Unit)
        arms.remove(side)?.disconnect()
    }

    private fun registerAck(side: ArmSide, opcode: Int, timeoutMs: Long): CompletableDeferred<Unit> {
        ackWaiters.remove(side)?.deferred?.complete(Unit)
        val deferred = CompletableDeferred<Unit>()
        ackWaiters[side] = AckWaiter(opcode, deferred)
        scope.launch {
            delay(timeoutMs)
            val waiter = ackWaiters.remove(side)
            if (waiter?.deferred === deferred) {
                deferred.complete(Unit)
            }
        }
        return deferred
    }

    private fun targetSide(preferred: ArmSide?): ArmSide =
        preferred ?: if (arms.containsKey(ArmSide.RIGHT)) ArmSide.RIGHT else ArmSide.LEFT

    private fun ensureHeartbeat() {
        if (heartbeatJob?.isActive == true) return
        heartbeatJob = scope.launch {
            // G1 firmware drops idle links after ~32s; pulse 0x25 every 8s.
            while (true) {
                delay(8000)
                if (arms.isNotEmpty()) {
                    val packet = G1Protocol.buildHeartbeatPacket(heartbeatSeq.incrementAndGet() and 0xff)
                    sendBothArms(packet)
                }
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    private fun updateConnectionState() {
        val connected = arms.entries.filter { it.value.isConnected }.map { it.key }.toSet()
        _connectedSides.value = connected
        _connectionState.value = G1ConnectionState(
            leftConnected = ArmSide.LEFT in connected,
            rightConnected = ArmSide.RIGHT in connected,
        )
    }

    internal fun setActiveDisplayCleanup(cleanup: () -> Unit) {
        activeDisplayCleanup = cleanup
    }

    internal fun clearActiveDisplay() {
        activeDisplayCleanup?.invoke()
        activeDisplayCleanup = null
    }

    internal fun clearActiveMic() {
        micActive = false
        activeMicSide = null
    }

    private fun hasScanPermission(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
}

private class AckWaiter(
    val opcode: Int,
    val deferred: CompletableDeferred<Unit>,
)

private inline fun AtomicInteger.getAndUpdate(update: (Int) -> Int): Int {
    var prev: Int
    var next: Int
    do {
        prev = get()
        next = update(prev)
    } while (!compareAndSet(prev, next))
    return prev
}
