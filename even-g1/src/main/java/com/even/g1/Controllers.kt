package com.even.g1

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Controls a paginated note shown via `showPaginatedText()`. */
public class PageController internal constructor(
    private val client: EvenG1Client,
    pages: List<String>,
    private val mode: TextDisplayMode,
    private val charsPerLine: Int,
    private val linesPerPage: Int,
) {
    @Volatile
    private var currentIndex = 0

    @Volatile
    private var pages: List<String> = pages

    private var tapJob: Job? = null

    public val currentPage: Int get() = currentIndex + 1
    public val totalPages: Int get() = pages.size

    internal fun bindTouchNavigation() {
        tapJob = client.events
            .filterIsInstance<G1Event.Tap>()
            .onEach { tap ->
                if (tap.count != 1) return@onEach
                when (tap.side) {
                    ArmSide.RIGHT -> if (currentIndex < pages.size - 1) render(currentIndex + 1)
                    ArmSide.LEFT -> if (currentIndex > 0) render(currentIndex - 1)
                }
            }
            .launchIn(client.scope)
    }

    internal suspend fun render(idx: Int) {
        currentIndex = idx.coerceIn(0, pages.size - 1)
        client.sendTextPage(pages[currentIndex], mode, currentIndex + 1, pages.size)
    }

    public suspend fun next() = render(currentIndex + 1)

    public suspend fun prev() = render(currentIndex - 1)

    public suspend fun goTo(pageIndex: Int) = render(pageIndex)

    /** Replaces the note content, re-paginates, and re-renders the current page. */
    public suspend fun updateText(text: String) {
        pages = G1Text.paginateLines(G1Text.wrapLines(text, charsPerLine), linesPerPage)
        currentIndex = currentIndex.coerceIn(0, pages.size - 1)
        render(currentIndex)
    }

    /** Unbinds tap listeners without clearing the glasses display. */
    public fun destroy() {
        tapJob?.cancel()
        tapJob = null
    }
}

/** Controls scrolling teleprompter text shown via `showScrollingText()`. */
public class ScrollController internal constructor(
    private val client: EvenG1Client,
    text: String,
    options: ScrollingTextOptions,
) {
    private val charsPerLine = options.charsPerLine
    private val header = options.headerLine
    private var bodyLines: List<String> = G1Text.wrapLines(text, options.charsPerLine)
    private val linesPerPage = if (options.linesPerPage >= 1) options.linesPerPage else 5
    private val bodyLinesPerPage = if (header != null) maxOf(0, linesPerPage - 1) else linesPerPage
    private var maxOffset = if (bodyLinesPerPage > 0) maxOf(0, bodyLines.size - bodyLinesPerPage) else 0
    private val scrollIntervalMs = if (options.lineIntervalMs >= 100) options.lineIntervalMs else 1400
    private val autoAdvance = options.autoAdvance
    private val loop = options.loop

    private var job: Job? = null

    @Volatile
    public var currentLineIndex: Int = 0
        private set

    @Volatile
    public var isPaused: Boolean = false
        private set

    @Volatile
    private var stopped = false

    private var hasOpenedSurface = false
    private var lastRenderedBody = ""

    public val totalLines: Int get() = bodyLines.size
    public val lines: List<String> get() = bodyLines.toList()

    private var onLineChange: ((LineChange) -> Unit)? = null

    public data class LineChange(val lineIndex: Int, val totalLines: Int, val visibleLines: List<String>)

    private val _lineChanges = MutableSharedFlow<LineChange>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Emits the visible line window each time the scroll advances, jumps, or is replaced. */
    public val lineChanges: SharedFlow<LineChange> = _lineChanges.asSharedFlow()

    internal fun setOnLineChange(handler: ((LineChange) -> Unit)?) {
        onLineChange = handler
    }

    internal suspend fun start() {
        renderWindow(force = true)
        lastScrollAt = System.currentTimeMillis()
        if ((autoAdvance && maxOffset > 0) || (header != null && header.tickMs() != Long.MAX_VALUE)) {
            job = client.scope.launch { runLoop() }
        }
    }

    private suspend fun runLoop() {
        while (isActive && !stopped) {
            val desired = desiredIntervalMs()
            if (desired == Long.MAX_VALUE) {
                // No auto-advance and no dynamic header cadence: nothing left to update.
                stopTimer()
                return
            }
            delay(desired)
            if (stopped || isPaused) continue

            val now = System.currentTimeMillis()
            if (autoAdvance && maxOffset > 0 && now - lastScrollAt >= maxOf(50, scrollIntervalMs - 20)) {
                if (currentLineIndex < maxOffset) {
                    currentLineIndex += 1
                    lastScrollAt = now
                } else if (loop) {
                    currentLineIndex = 0
                    lastScrollAt = now
                } else if (!(header != null && header.tickMs() != Long.MAX_VALUE)) {
                    stopTimer()
                    return
                }
            }
            runCatching { renderWindow(false) }
        }
    }

    private var lastScrollAt = System.currentTimeMillis()

    private fun desiredIntervalMs(): Long {
        val headerTick = header?.tickMs() ?: Long.MAX_VALUE
        return if (!autoAdvance) headerTick else minOf(scrollIntervalMs, headerTick).coerceAtLeast(100)
    }

    private fun stopTimer() {
        stopped = true
        job?.cancel()
        job = null
    }

    internal suspend fun renderWindow(force: Boolean) {
        val visibleLines = bodyLines.drop(currentLineIndex).take(bodyLinesPerPage)
        val slice = visibleLines.joinToString("\n")
        val body = header?.let { h -> if (slice.isEmpty()) h.render() else "${h.render()}\n$slice" } ?: slice
        if (!force && body == lastRenderedBody) return
        // Open once with 0x31 (streaming), then switch to 0x51 (interactive) and
        // write both arms concurrently to eliminate left-eye ACK skew.
        val frameMode = if (hasOpenedSurface) TextDisplayMode.INTERACTIVE else TextDisplayMode.STREAMING
        hasOpenedSurface = true
        lastRenderedBody = body
        client.sendTextPage(body, frameMode, 1, 1, concurrent = true)
        val change = LineChange(currentLineIndex, bodyLines.size, visibleLines)
        onLineChange?.invoke(change)
        _lineChanges.tryEmit(change)
    }

    public fun pause() {
        isPaused = true
    }

    public fun resume() {
        isPaused = false
    }

    public suspend fun jumpToLine(lineIndex: Int) {
        if (stopped) return
        currentLineIndex = lineIndex.coerceIn(0, maxOffset)
        lastScrollAt = System.currentTimeMillis()
        renderWindow(force = true)
    }

    /** Replaces the scrolling text, re-wraps lines, and re-renders from the top. */
    public suspend fun updateText(text: String) {
        bodyLines = G1Text.wrapLines(text, charsPerLine)
        maxOffset = if (bodyLinesPerPage > 0) maxOf(0, bodyLines.size - bodyLinesPerPage) else 0
        currentLineIndex = 0
        lastScrollAt = System.currentTimeMillis()
        stopped = false
        renderWindow(force = true)
        ensureRunLoop()
    }

    private fun ensureRunLoop() {
        if (job != null || stopped) return
        val headerDynamic = header != null && header.tickMs() != Long.MAX_VALUE
        if ((autoAdvance && maxOffset > 0) || headerDynamic) {
            job = client.scope.launch { runLoop() }
        }
    }

    public suspend fun stop(clear: Boolean = false) {
        stopTimer()
        if (clear) client.clearScreen()
    }

    internal fun internalStop() {
        stopTimer()
    }
}

/** Controls the native firmware teleprompter shown via `startTeleprompter()`. */
public class TeleprompterController internal constructor(
    private val client: EvenG1Client,
    initialText: String,
    private val options: NativeTeleprompterOptions,
) {
    @Volatile
    public var text: String = initialText
        private set

    @Volatile
    public var progressPercent: Int = options.progressPercent.coerceIn(0, 100)
        private set

    @Volatile
    public var isActive: Boolean = false
        private set

    private var currentMark = 0
    private var syncJob: Job? = null
    private var progressJob: Job? = null

    private val _progress = MutableStateFlow(
        TeleprompterProgress(progressPercent, 0L, options.talkDurationMs),
    )

    /** Observable talk progress; updated by the talk timer, [setPosition], and [updateText]. */
    public val progress: StateFlow<TeleprompterProgress> = _progress.asStateFlow()

    internal suspend fun start() {
        val initPackets = G1Protocol.buildTeleprompterInitPackets(
            text = text,
            mode = options.mode,
            countdownSeconds = options.countdownSeconds,
            progressPercent = progressPercent,
            seq = client.nextTeleprompterSeq(),
        )

        client.enqueueTx {
            if (options.clearFirst) {
                client.sendBothArms(G1Protocol.buildClearPacket(), waitForLeftAck = true)
                if (options.initDelayMs > 0) delay(options.initDelayMs)
            }
            for (packet in initPackets) {
                client.sendBothArmsConcurrent(packet)
            }
        }

        isActive = true
        if (options.syncIntervalMs > 0) {
            syncJob = client.scope.launch {
                while (isActive && this@TeleprompterController.isActive) {
                    delay(options.syncIntervalMs)
                    client.sendBothArmsConcurrent(
                        G1Protocol.buildTeleprompterSyncPacket(client.nextTeleprompterSyncSeq()),
                    )
                }
            }
        }

        if (options.talkDurationMs > 0) {
            startTalkProgress()
        }
    }

    private fun startTalkProgress() {
        val talkStartAt = System.currentTimeMillis()
        progressJob = client.scope.launch {
            while (isActive && this@TeleprompterController.isActive && progressPercent < 100) {
                delay(maxOf(50, options.progressIntervalMs))
                val elapsedMs = (System.currentTimeMillis() - talkStartAt).coerceAtLeast(0)
                val remainingMs = (options.talkDurationMs - elapsedMs).coerceAtLeast(0)
                val nextPct = minOf(100, ((elapsedMs.toFloat() / options.talkDurationMs) * 100).toInt())
                if (nextPct != progressPercent) {
                    progressPercent = nextPct
                    client.sendBothArmsConcurrent(
                        G1Protocol.buildTeleprompterPositionPacket(progressPercent, currentMark, client.nextTeleprompterSeq()),
                    )
                    val progress = TeleprompterProgress(progressPercent, elapsedMs, remainingMs)
                    _progress.value = progress
                    options.onProgress?.invoke(progress)
                }
            }
        }
    }

    /** Replaces the teleprompter text, optionally updating progress and mark position. */
    public suspend fun updateText(nextText: String, updateOptions: TeleprompterUpdateOptions = TeleprompterUpdateOptions()) {
        if (!isActive) return
        text = nextText
        updateOptions.progressPercent?.let {
            progressPercent = it.coerceIn(0, 100)
            _progress.value = _progress.value.copy(progressPercent = progressPercent)
        }
        updateOptions.markPosition?.let { currentMark = it.coerceIn(0, 0xffff) }
        val packets = G1Protocol.buildTeleprompterTextPackets(
            text = text,
            options = TeleprompterUpdateOptions(
                highlight = updateOptions.highlight,
                progressPercent = progressPercent,
                markPosition = currentMark,
            ),
            seq = client.nextTeleprompterSeq(),
        )
        client.enqueueTx {
            for (packet in packets) {
                client.sendBothArmsConcurrent(packet)
            }
        }
    }

    public suspend fun setPosition(progressPercent: Int, markPosition: Int = currentMark) {
        if (!isActive) return
        this.progressPercent = progressPercent.coerceIn(0, 100)
        currentMark = markPosition.coerceIn(0, 0xffff)
        _progress.value = _progress.value.copy(progressPercent = this.progressPercent)
        client.sendBothArmsConcurrent(
            G1Protocol.buildTeleprompterPositionPacket(this.progressPercent, currentMark, client.nextTeleprompterSeq()),
        )
    }

    public suspend fun stop(clear: Boolean = true) {
        val wasActive = isActive
        internalStop()
        if (!wasActive) return
        client.enqueueTx {
            client.sendBothArmsConcurrent(G1Protocol.buildTeleprompterExitPacket(client.nextTeleprompterSeq()))
            if (clear) client.sendBothArms(G1Protocol.buildClearPacket())
        }
    }

    internal fun internalStop() {
        isActive = false
        syncJob?.cancel()
        progressJob?.cancel()
        syncJob = null
        progressJob = null
    }
}

/** Controls the native live-streaming text channel shown via `startLiveText()`. */
public class LiveTextController internal constructor(
    private val client: EvenG1Client,
    initialText: String,
    private val options: LiveTextOptions,
) {
    @Volatile
    public var text: String = initialText
        private set

    @Volatile
    public var isActive: Boolean = false
        private set

    private var keepaliveJob: Job? = null

    private val _textState = MutableStateFlow(initialText)

    /** Observable current text; collect to mirror live captions into app UI. */
    public val textState: StateFlow<String> = _textState.asStateFlow()

    internal suspend fun start() {
        client.enqueueTx {
            if (options.clearFirst) {
                client.sendBothArms(G1Protocol.buildClearPacket(), waitForLeftAck = true)
                if (options.initDelayMs > 0) delay(options.initDelayMs)
            }
            client.arm(ArmSide.RIGHT)?.enqueueWrite(G1Protocol.buildLiveTextDashboardProbePacket())
            client.sendBothArms(G1Protocol.buildLiveTextInitPacket())
            if (options.initDelayMs > 0) delay(options.initDelayMs)
            client.resetLiveTextSeq()
        }

        if (text.isNotEmpty()) {
            pushText(text)
        }

        isActive = true
        if (options.keepaliveIntervalMs > 0) {
            keepaliveJob = client.scope.launch {
                while (isActive && this@LiveTextController.isActive) {
                    delay(options.keepaliveIntervalMs)
                    client.sendBothArms(G1Protocol.buildLiveTextKeepalivePacket(client.nextLiveKeepaliveSeq()))
                }
            }
        }
    }

    private suspend fun pushText(nextText: String) {
        val seq = client.currentLiveTextSeq()
        val result = G1Protocol.buildLiveTextPackets(nextText, seq, options)
        client.setLiveTextSeq(result.nextSeq)
        client.enqueueTx {
            for (packet in result.packets) {
                client.sendBothArmsConcurrent(packet)
            }
        }
    }

    public suspend fun update(nextText: String) {
        if (!isActive) return
        text = nextText
        _textState.value = nextText
        pushText(text)
    }

    public suspend fun append(delta: String) {
        if (!isActive || delta.isEmpty()) return
        text += delta
        _textState.value = text
        pushText(text)
    }

    public suspend fun stop(clear: Boolean = false) {
        isActive = false
        keepaliveJob?.cancel()
        keepaliveJob = null
        if (clear) client.clearScreen()
    }

    internal fun internalStop() {
        isActive = false
        keepaliveJob?.cancel()
        keepaliveJob = null
    }
}

/** Controls a turn-by-turn navigation session started via `startNavigation()`. */
public class NavigationController internal constructor(
    private val client: EvenG1Client,
    private var info: NavigationInfo,
    private val bootstrapMaps: Boolean,
    private val packetDelayMs: Long,
    private val syncIntervalMs: Long,
    private val miniMapBytes: ByteArray?,
    private val panoramicMapBytes: ByteArray?,
) {
    @Volatile
    public var isActive: Boolean = false
        private set

    private var syncJob: Job? = null

    private val _infoState = MutableStateFlow(info)

    /** Observable trip card content; updated by [update]. */
    public val infoState: StateFlow<NavigationInfo> = _infoState.asStateFlow()

    internal suspend fun start() {
        val initialTripPacket = G1Protocol.buildNavTripStatusPacket(client.nextNavSeq(), info)
        client.enqueueTx {
            client.sendBothArms(G1Protocol.buildClearPacket())
            client.sendBothArms(G1Protocol.buildNavInitPacket(client.nextNavSeq()))
            client.sendBothArms(G1Protocol.buildNavSyncPacket(client.nextNavSeq()))
            if (bootstrapMaps) {
                sendMapSequence(
                    miniMapBytes ?: G1Protocol.buildNavBlankMiniMap(),
                    panoramicMapBytes ?: G1Protocol.buildNavBlankPanoramicMap(),
                )
            }
            client.sendBothArms(initialTripPacket)
            client.sendBothArms(G1Protocol.buildNavSyncPacket(client.nextNavSeq()))
        }

        isActive = true
        if (syncIntervalMs > 0) {
            syncJob = client.scope.launch {
                while (isActive && this@NavigationController.isActive) {
                    delay(syncIntervalMs)
                    val target = if (client.arm(ArmSide.RIGHT) != null) ArmSide.RIGHT else ArmSide.LEFT
                    client.writeArm(target, G1Protocol.buildNavSyncPacket(client.nextNavSeq()))
                }
            }
        }
    }

    private suspend fun sendMapSequence(miniMap: ByteArray, panoramic: ByteArray) {
        val miniRes = G1Protocol.buildNavMiniMapPackets(client.nextNavSeq(), miniMap)
        val panoRes = G1Protocol.buildNavPanoramicPackets(miniRes.nextSeq, panoramic)
        val allMapPackets = miniRes.packets + panoRes.packets

        for (side in listOf(ArmSide.LEFT, ArmSide.RIGHT)) {
            val arm = client.arm(side) ?: continue
            for (packet in allMapPackets) {
                arm.enqueueWrite(packet)
                if (packetDelayMs > 0) delay(packetDelayMs)
            }
        }
    }

    /** Updates the turn-by-turn card content. */
    public suspend fun update(nextInfo: NavigationInfo) {
        if (!isActive) return
        info = nextInfo
        _infoState.value = nextInfo
        val tripPacket = G1Protocol.buildNavTripStatusPacket(client.nextNavSeq(), nextInfo)
        client.enqueueTx {
            client.sendBothArms(tripPacket)
            client.sendBothArms(G1Protocol.buildNavSyncPacket(client.nextNavSeq()))
        }
    }

    public suspend fun arrive(prompt: String = "Arrived") {
        if (!isActive) return
        internalStop()
        client.sendBoth(G1Protocol.buildNavArrivedPacket(client.nextNavSeq(), prompt))
    }

    public suspend fun stop() {
        val wasActive = isActive
        internalStop()
        if (!wasActive) return
        client.enqueueTx {
            client.sendBothArms(G1Protocol.buildNavExitPacket(client.nextNavSeq()))
            client.sendBothArms(G1Protocol.buildClearPacket())
        }
    }

    internal fun internalStop() {
        isActive = false
        syncJob?.cancel()
        syncJob = null
    }
}

/** Continuous LC3 microphone stream controller returned by `startMicrophone()`. */
public class MicStreamController internal constructor(
    private val client: EvenG1Client,
    public val side: ArmSide,
    audioFlow: SharedFlow<G1Event.AudioData>,
    private val callbackJob: Job?,
    private val onStateChange: ((Boolean) -> Unit)?,
) {
    /** Inbound raw `0xF1` LC3 audio frames (10 x 20-byte frames = 100ms per notification). */
    public val audio: SharedFlow<G1Event.AudioData> = audioFlow.asSharedFlow()

    @Volatile
    public var isActive: Boolean = true
        private set

    /** Stops the mic session (`0x0E 0x00`) and detaches observers. */
    public suspend fun stop() {
        if (!isActive) return
        isActive = false
        callbackJob?.cancel()
        onStateChange?.invoke(false)
        client.stopMicrophone(side)
    }
}
