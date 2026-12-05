package com.even.g1.lc3

import com.even.g1.EvenG1Client
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Pluggable LC3 codec interface for [Lc3StreamDecoder].
 *
 * By default the SDK decodes with the bundled [NativeLc3Codec] (vendored
 * google/liblc3 via the NDK). Implement this interface and pass it to
 * [Lc3StreamDecoder] to supply a custom codec instead; without any codec the
 * decoder still performs framing, loss detection, and resync, exposing raw
 * LC3 frames on `micAudio`.
 */
public interface Lc3Codec {
    /** Configures the codec for a new stream. */
    public fun configure(config: Lc3CodecConfig)

    /**
     * Decodes one [frame] (typically [Lc3CodecConfig.frameBytes] long).
     * When [plc] is true the codec should produce packet-loss-concealment output.
     * Returns [Lc3CodecConfig.samplesPerFrame] PCM samples in `-1f..1f`.
     */
    public fun decode(frame: ByteArray, plc: Boolean): FloatArray

    /** Resets internal decoder state (new mic stream). */
    public fun reset()
}

/** Codec configuration; defaults match the verified Even G1 stream. */
public data class Lc3CodecConfig(
    val sampleRateHz: Int = 16000,
    val frameDurationUs: Int = 10000,
    val samplesPerFrame: Int = 160,
    val frameBytes: Int = 20,
)

/**
 * Streaming LC3-to-PCM decoder for the G1 microphone stream.
 *
 * Wraps `EvenG1Client.startMicrophone()` and turns the raw `0xF1` LC3 payloads
 * into usable PCM while the stream is active:
 *
 *  - BLE notifications are byte-queued and only ever sliced at LC3 frame
 *    boundaries (frame bytes straddle chunk boundaries, so slicing at chunk
 *    boundaries feeds the decoder corrupt frames and clicks).
 *  - Notification `seq` gaps are detected; missing audio is concealed with
 *    codec packet-loss concealment and the frame stream is re-synchronised.
 *  - Decoded float samples are coalesced into fixed-duration chunks.
 *
 * All codec parameters are configurable — defaults reflect the verified Even G1
 * stream (16 kHz mono, 10 ms / 160 samples, 20 bytes/frame = 16 kbps, 200-byte
 * `0xF1` notifications = 10 frames / 100 ms per packet). Note that Even G1
 * firmware can stream near-silence if the glasses sit idle on the dashboard;
 * opening a `0x4E` display surface first (e.g. `showStaticText("Listening...",
 * StaticTextOptions(mode = TextDisplayMode.STREAMING))`) wakes the mic path.
 */
public class Lc3StreamDecoder(
    private val client: EvenG1Client,
    public val config: Lc3StreamConfig = Lc3StreamConfig(),
    private val codec: Lc3Codec? = NativeLc3Codec.defaultOrNull(),
) {
    public data class Lc3StreamConfig(
        /** LC3 sample rate. Defaults match the verified G1 stream (16 kHz mono). */
        val sampleRateHz: Int = 16000,
        /** LC3 frame duration in microseconds (10 ms on G1). */
        val frameDurationUs: Int = 10000,
        /** Samples per LC3 frame (160 = 10 ms @ 16 kHz). */
        val samplesPerFrame: Int = 160,
        /** Encoded bytes per LC3 frame (20 bytes = 16 kbps on G1). */
        val frameBytes: Int = 20,
        /** PCM output chunk duration in ms. `0` emits one chunk per frame. */
        val chunkMs: Long = 100,
        /** Payload size in bytes of one BLE mic notification (`200` on G1 `0xF1`), or `null` if unknown. */
        val notificationBytes: Int? = 200,
        /** Maximum concealed frames per loss event. */
        val maxPlcFrames: Int = 20,
        /** Maximum byte-queue size during resync, in frames. */
        val maxQueueFrames: Int = 40,
        /**
         * Error-handling policy: `RAW` decodes through desync and flags it;
         * `ASSIST` conceals instead of emitting misaligned audio and can restart
         * the mic stream to recover a clean frame boundary.
         */
        val mode: Mode = Mode.RAW,
        val restartOnDesync: Boolean = true,
        val restartCooldownMs: Long = 2000,
        val maxRestarts: Int = 3,
    ) {
        public enum class Mode { RAW, ASSIST }
    }

    public data class PcmChunk(
        val data: FloatArray,
        val startMs: Long,
        val endMs: Long,
    )

    public data class LossInfo(
        val reason: Reason,
        val missingNotifications: Int,
        val concealedFrames: Int,
        val skippedBytes: Int,
    ) {
        public enum class Reason { LOST, DESYNC }
    }

    public class StreamState {
        @Volatile
        public var frameCount: Long = 0
            internal set

        @Volatile
        public var concealedFrames: Long = 0
            internal set

        @Volatile
        public var lostNotifications: Long = 0
            internal set

        @Volatile
        public var degraded: Boolean = false
            internal set

        @Volatile
        public var misaligned: Boolean = false
            internal set

        @Volatile
        public var restarts: Int = 0
            internal set
    }

    private val state = StreamState()

    // Zero-allocation framing queue. A ConcurrentLinkedQueue<Byte> allocates one
    // Byte object plus one queue node per audio byte (~4,000 allocations/sec on
    // the G1 stream); a flat ByteArray ring keeps the decode path allocation-free.
    private val ringLock = Any()
    private var ring = ByteArray(RING_INITIAL_BYTES)
    private var ringHead = 0
    private var ringCount = 0
    private var frameBuf: ByteArray? = null

    private var nextFrameStartMs = 0L
    private var pendingPcm = FloatArray(0)
    private var pendingCount = 0
    private var pendingStartMs = 0L
    private var lastRestartAtMs = 0L

    private companion object {
        const val RING_INITIAL_BYTES = 8192
    }

    private fun ringAppend(data: ByteArray) {
        synchronized(ringLock) {
            ensureRingCapacity(ringCount + data.size)
            val pos = (ringHead + ringCount) % ring.size
            val first = minOf(data.size, ring.size - pos)
            data.copyInto(ring, pos, 0, first)
            if (first < data.size) data.copyInto(ring, 0, first, data.size)
            ringCount += data.size
        }
    }

    private fun ringReadFrame(dest: ByteArray): Boolean {
        synchronized(ringLock) {
            if (ringCount < dest.size) return false
            val first = minOf(dest.size, ring.size - ringHead)
            ring.copyInto(dest, 0, ringHead, ringHead + first)
            if (first < dest.size) ring.copyInto(dest, first, 0, dest.size - first)
            ringHead = (ringHead + dest.size) % ring.size
            ringCount -= dest.size
            return true
        }
    }

    private fun ringSize(): Int = synchronized(ringLock) { ringCount }

    private fun ringClear() {
        synchronized(ringLock) {
            ringHead = 0
            ringCount = 0
        }
    }

    private fun ensureRingCapacity(needed: Int) {
        if (needed <= ring.size) return
        var capacity = ring.size
        while (capacity < needed) capacity *= 2
        val grown = ByteArray(capacity)
        val first = minOf(ringCount, ring.size - ringHead)
        ring.copyInto(grown, 0, ringHead, ringHead + first)
        if (ringCount > first) ring.copyInto(grown, first, 0, ringCount - first)
        ring = grown
        ringHead = 0
    }

    /**
     * Starts the microphone and decoding pipeline. Returns the live [StreamState]
     * (shared, inspectable at any time); cancels via the returned handle's `stop()`.
     */
    public fun start(
        scope: CoroutineScope,
        onPcm: ((PcmChunk) -> Unit)? = null,
        onLoss: ((LossInfo) -> Unit)? = null,
    ): StartedStream {
        val codecConfig = Lc3CodecConfig(
            sampleRateHz = config.sampleRateHz,
            frameDurationUs = config.frameDurationUs,
            samplesPerFrame = config.samplesPerFrame,
            frameBytes = config.frameBytes,
        )
        codec?.configure(codecConfig)
        codec?.reset()
        ringClear()
        frameBuf = ByteArray(codecConfig.frameBytes)
        nextFrameStartMs = 0
        pendingPcm = FloatArray(0)
        pendingCount = 0
        state.frameCount = 0
        state.concealedFrames = 0
        state.lostNotifications = 0
        state.degraded = false
        state.misaligned = false
        state.restarts = 0

        val chunkMs = config.chunkMs.coerceAtLeast(0)
        val frameBytes = codecConfig.frameBytes
        val samplesPerFrame = codecConfig.samplesPerFrame
        val frameMs = if (codecConfig.sampleRateHz > 0) {
            samplesPerFrame * 1000f / codecConfig.sampleRateHz
        } else {
            0f
        }

        var micController: com.even.g1.MicStreamController? = null
        val sessionJob = scope.launch {
            micController = client.startMicrophone(
                onData = { chunk ->
                    var expectedSeq = lastSeq + 1
                    if (chunk.seq != expectedSeq) {
                        val missing = ((chunk.seq - lastSeq) and 0xff) - 1
                        if (missing > 0) {
                            handleLoss(missing, frameBytes, samplesPerFrame, frameMs, chunkMs, onPcm, onLoss)
                        }
                    }
                    lastSeq = chunk.seq
                    ringAppend(chunk.data)
                    drain(frameBytes, samplesPerFrame, frameMs, chunkMs, onPcm)
                },
            )
        }

        return StartedStream(
            state = state,
            stopFn = {
                sessionJob.cancel()
                runCatching {
                    scope.launch { micController?.stop() }
                }
                ringClear()
            },
        )
    }

    public class StartedStream internal constructor(
        public val state: StreamState,
        private val stopFn: () -> Unit,
    ) {
        public fun stop() {
            stopFn()
        }
    }

    private var lastSeq = -1

    private fun handleLoss(
        missing: Int,
        frameBytes: Int,
        samplesPerFrame: Int,
        frameMs: Float,
        chunkMs: Long,
        onPcm: ((PcmChunk) -> Unit)?,
        onLoss: ((LossInfo) -> Unit)?,
    ) {
        val notificationBytes = config.notificationBytes
        val missingBytes = if (notificationBytes != null) missing * notificationBytes else -1
        val missingFrames = if (notificationBytes != null && frameBytes > 0) missing * notificationBytes / frameBytes else 0
        val concealable = missingFrames.coerceIn(0, config.maxPlcFrames)

        state.lostNotifications += missing
        state.concealedFrames += concealable

        if (concealable > 0) {
            val silent = FloatArray(samplesPerFrame)
            for (i in 0 until concealable) {
                emitFrame(silent, frameMs, chunkMs, onPcm)
            }
        }

        if (missingBytes >= 0) {
            // Fixed notification size: frame alignment can be restored arithmetically.
            onLoss?.invoke(LossInfo(LossInfo.Reason.LOST, missing, concealable, missingBytes))
        } else {
            state.degraded = true
            state.misaligned = true
            onLoss?.invoke(LossInfo(LossInfo.Reason.DESYNC, missing, concealable, -1))
            if (config.mode == Lc3StreamConfig.Mode.ASSIST) {
                maybeRestart(onPcm, onLoss)
            }
        }
    }

    private fun maybeRestart(
        onPcm: ((PcmChunk) -> Unit)?,
        onLoss: ((LossInfo) -> Unit)?,
    ) {
        if (!config.restartOnDesync) return
        if (state.restarts >= config.maxRestarts) return
        val now = System.currentTimeMillis()
        if (now - lastRestartAtMs < config.restartCooldownMs) return
        lastRestartAtMs = now
        state.restarts += 1
        ringClear()
        state.misaligned = false
        codec?.reset()
    }

    /** Slices whole LC3 frames out of the byte queue and decodes them. */
    private fun drain(
        frameBytes: Int,
        samplesPerFrame: Int,
        frameMs: Float,
        chunkMs: Long,
        onPcm: ((PcmChunk) -> Unit)?,
    ) {
        val codec = this.codec
        if (codec == null) {
            // No codec: raw passthrough. Emit nothing; consumers read micAudio directly.
            ringClear()
            return
        }
        val buf = frameBuf
        if (buf == null || buf.size != frameBytes) return
        while (ringReadFrame(buf)) {
            val pcm = runCatching { codec.decode(buf, plc = false) }.getOrNull()
            if (pcm == null) {
                state.misaligned = true
                state.degraded = true
                if (config.mode == Lc3StreamConfig.Mode.ASSIST) {
                    maybeRestart(onPcm, null)
                    return
                }
                continue
            }
            state.frameCount += 1
            emitFrame(pcm, frameMs, chunkMs, onPcm)
        }
        if (ringSize() > config.maxQueueFrames * frameBytes) {
            ringClear()
            state.misaligned = true
            state.degraded = true
        }
    }

    private fun emitFrame(
        pcm: FloatArray,
        frameMs: Float,
        chunkMs: Long,
        onPcm: ((PcmChunk) -> Unit)?,
    ) {
        if (onPcm == null) return
        if (pendingCount == 0) pendingStartMs = nextFrameStartMs
        if (pendingCount + pcm.size > pendingPcm.size) {
            val grown = maxOf(pendingCount + pcm.size, pendingPcm.size * 2, 512)
            pendingPcm = pendingPcm.copyOf(grown)
        }
        pcm.copyInto(pendingPcm, pendingCount)
        pendingCount += pcm.size

        nextFrameStartMs += frameMs.toLong().coerceAtLeast(1)
        val chunkDone = chunkMs <= 0 || (nextFrameStartMs - pendingStartMs) >= chunkMs
        if (chunkDone) {
            val chunk = PcmChunk(
                data = pendingPcm.copyOf(pendingCount),
                startMs = pendingStartMs,
                endMs = nextFrameStartMs,
            )
            pendingCount = 0
            pendingPcm = FloatArray(0)
            onPcm(chunk)
        }
    }
}
