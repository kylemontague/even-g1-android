package com.even.g1

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.View
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Image sources accepted by [BitmapAnimationFrame] — anything [EvenG1Client.showBitmap]
 * accepts, plus a draw-lambda canvas source for programmatic frames.
 */
public sealed interface BmpImageSource {
    /** Pre-encoded 576x136 1-bit BMP bytes (sent as-is). */
    public data class RawBmp(val bmp: ByteArray) : BmpImageSource

    public data class OfBitmap(val bitmap: Bitmap) : BmpImageSource

    public data class OfPixels(val pixels: IntArray) : BmpImageSource

    /** A drawable resource (`R.drawable.*`, vector drawables included). */
    public data class OfResource(@androidx.annotation.DrawableRes val resId: Int) : BmpImageSource

    public data class OfDrawable(val drawable: Drawable) : BmpImageSource

    /** An image Uri, decoded with downsampling. */
    public data class OfUri(val uri: Uri) : BmpImageSource

    /** A snapshot of any laid-out [View]. */
    public data class OfView(val view: View) : BmpImageSource

    /** Draws directly onto a ready 576x136 black [Canvas]. */
    public data class OfCanvas(val draw: (Canvas) -> Unit) : BmpImageSource
}

/** One frame of a bitmap animation. */
public data class BitmapAnimationFrame(
    val image: BmpImageSource,
    /** Per-frame display duration; falls back to [BitmapAnimationOptions.frameDurationMs]. */
    val durationMs: Long? = null,
    /** Free-form label surfaced through frame events (e.g. a chord name). */
    val label: String? = null,
)

/** Fired once a frame is fully on screen. */
public data class BitmapFrameInfo(
    /** 0-based index of the frame now on screen. */
    val index: Int,
    val total: Int,
    val label: String?,
    val startedAt: Long,
)

/** Options for [EvenG1Client.startBitmapAnimation]. */
public data class BitmapAnimationOptions(
    /** Default per-frame display duration in ms. Default: `1000`. Minimum: `50`. */
    val frameDurationMs: Long = 1000,
    /** Restart from frame 0 after the last frame. Default: `false`. */
    val loop: Boolean = false,
    /** Advance automatically after start. Default: `true`; `false` shows frame 0 and waits. */
    val autoplay: Boolean = true,
    /** Inter-packet delay in ms (`0`–`100`). Default: `8`. */
    val packetDelayMs: Long = 8,
    /** Encode options applied to every frame image. */
    val imageOptions: BmpSendOptions = BmpSendOptions(),
    /** Fires once a frame is fully on screen. */
    val onFrame: ((BitmapFrameInfo) -> Unit)? = null,
)

/**
 * Plays a sequence of bitmap frames on the display, e-ink style. Frames are
 * encoded and packetised up-front; each frame is streamed to both arms
 * concurrently, held on screen for its duration, then the next frame streams.
 *
 * Mirrors the web SDK's `startBitmapAnimation`: pause/resume, stepping,
 * jumping, looping, and live frame replacement (`setFrames`) for song-synced
 * sequences such as chords.
 *
 * Observe [frameChanges] (or pass [BitmapAnimationOptions.onFrame]) to drive
 * app UI from playback.
 */
public class BitmapAnimationController internal constructor(
    private val client: EvenG1Client,
    frames: List<BitmapAnimationFrame>,
    private val options: BitmapAnimationOptions,
    private val encoder: suspend (BmpImageSource) -> ByteArray,
) {
    private class EncodedFrame(val packets: G1Bmp.BmpPackets, val durationMs: Long, val label: String?)

    private val mutex = Mutex()
    private val loop = options.loop
    private val defaultDurationMs = if (options.frameDurationMs >= 50) options.frameDurationMs else 1000

    @Volatile
    private var raw: List<BitmapAnimationFrame> = frames

    @Volatile
    private var frames: List<EncodedFrame> = emptyList()

    private var timerJob: Job? = null

    @Volatile
    public var currentIndex: Int = 0
        private set

    @Volatile
    public var isPlaying: Boolean = false
        private set

    @Volatile
    public var isPaused: Boolean = false
        private set

    @Volatile
    private var stopped = false

    public val frameCount: Int
        get() = frames.size

    private val _frameChanges = MutableSharedFlow<BitmapFrameInfo>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Emits a [BitmapFrameInfo] each time a frame is fully on screen. */
    public val frameChanges: SharedFlow<BitmapFrameInfo> = _frameChanges.asSharedFlow()

    internal suspend fun start() {
        frames = coroutineScope { raw.map { async { encodeFrame(it) } }.awaitAll() }
        showFrame(0)
        if (stopped) return
        client.setActiveDisplayCleanup { internalStop() }
        if (frames.size > 1 && options.autoplay) {
            isPlaying = true
            mutex.withLock { scheduleNext() }
        }
    }

    /** Freezes playback on the current frame; the display keeps showing it. */
    public fun pause() {
        if (stopped) return
        isPaused = true
        timerJob?.cancel()
        timerJob = null
    }

    /** Resumes playback from the current frame. */
    public fun resume() {
        if (stopped) return
        isPaused = false
        isPlaying = true
        client.scope.launch { mutex.withLock { scheduleNext() } }
    }

    public suspend fun stop(clear: Boolean = false) {
        val wasStopped = stopped
        internalStop()
        if (!wasStopped && clear) client.clearScreen()
    }

    public suspend fun next() {
        mutex.withLock {
            if (stopped || frames.size < 2) return
            showFrame((currentIndex + 1) % frames.size)
            if (isPlaying && !isPaused) scheduleNext()
        }
    }

    public suspend fun prev() {
        mutex.withLock {
            if (stopped || frames.size < 2) return
            showFrame((currentIndex - 1 + frames.size) % frames.size)
            if (isPlaying && !isPaused) scheduleNext()
        }
    }

    /** Jumps to [index] (clamped) and displays that frame immediately. */
    public suspend fun goTo(index: Int) {
        mutex.withLock {
            if (stopped || frames.isEmpty()) return
            showFrame(index.coerceIn(0, frames.size - 1))
        }
    }

    /**
     * Replaces the frame list live (e.g. a song-synced chord sequence) and
     * re-renders the current index.
     */
    public suspend fun setFrames(nextFrames: List<BitmapAnimationFrame>) {
        require(nextFrames.isNotEmpty()) { "setFrames requires at least one frame" }
        val encoded = coroutineScope { nextFrames.map { async { encodeFrame(it) } }.awaitAll() }
        mutex.withLock {
            raw = nextFrames
            frames = encoded
            if (currentIndex >= frames.size) currentIndex = frames.size - 1
            if (stopped) return
            showFrame(currentIndex)
            if (isPlaying && !isPaused) scheduleNext()
        }
    }

    internal fun internalStop() {
        stopped = true
        isPlaying = false
        timerJob?.cancel()
        timerJob = null
    }

    private suspend fun encodeFrame(frame: BitmapAnimationFrame): EncodedFrame {
        val rawDuration = frame.durationMs
        val duration = if (rawDuration != null && rawDuration >= 50) rawDuration else defaultDurationMs
        val bytes = encoder(frame.image)
        return EncodedFrame(G1Bmp.buildBmpPackets(bytes), duration, frame.label)
    }

    private suspend fun showFrame(index: Int) {
        val frame = frames[index]
        client.streamBmpPackets(frame.packets, options.packetDelayMs, null)
        if (stopped) return
        currentIndex = index
        val info = BitmapFrameInfo(index, frames.size, frame.label, System.currentTimeMillis())
        _frameChanges.tryEmit(info)
        runCatching { options.onFrame?.invoke(info) }
    }

    /** Must be called while holding [mutex]. */
    private fun scheduleNext() {
        if (stopped || isPaused || !isPlaying) return
        timerJob?.cancel()
        val delayMs = maxOf(50, frames.getOrNull(currentIndex)?.durationMs ?: defaultDurationMs)
        timerJob = client.scope.launch {
            delay(delayMs)
            mutex.withLock {
                if (stopped || isPaused || !isPlaying) return@withLock
                val next = if (currentIndex + 1 < frames.size) {
                    currentIndex + 1
                } else if (loop) {
                    0
                } else {
                    isPlaying = false
                    return@withLock
                }
                showFrame(next)
                scheduleNext()
            }
        }
    }
}
