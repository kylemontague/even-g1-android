package com.even.g1.lc3

/**
 * LC3 decoder backed by the vendored [google/liblc3](https://github.com/google/liblc3)
 * C library (Apache-2.0, see `src/main/cpp/liblc3/LICENSE`), built into the SDK via
 * the Android NDK and loaded with `System.loadLibrary("g1_lc3")`.
 *
 * This is the SDK's out-of-the-box codec: [Lc3StreamDecoder] uses it by default
 * whenever the native library is available on the device, so mic streams decode to
 * PCM without any extra dependency or setup. Pass an explicit codec to
 * [Lc3StreamDecoder] to override it (e.g. your own [Lc3Codec] implementation).
 *
 * [isAvailable] reports whether the native library loaded on this runtime; on JVM
 * unit-test or non-NDK environments it is `false` and the decoder falls back to
 * raw-frame-only behaviour.
 */
public class NativeLc3Codec : Lc3Codec {

    private var config: Lc3CodecConfig = Lc3CodecConfig()
    private var handle: Long = 0L

    public companion object {
        /** True when the bundled liblc3 native library loaded successfully. */
        @JvmStatic
        public val isAvailable: Boolean by lazy {
            runCatching { System.loadLibrary("g1_lc3") }.isSuccess
        }

        /** Returns a fresh [NativeLc3Codec] when available, otherwise `null`. */
        internal fun defaultOrNull(): Lc3Codec? = if (isAvailable) NativeLc3Codec() else null
    }

    override fun configure(config: Lc3CodecConfig) {
        this.config = config
        reset()
    }

    override fun decode(frame: ByteArray, plc: Boolean): FloatArray {
        val h = handle
        check(h != 0L) { "NativeLc3Codec used before configure()." }
        val samples = config.samplesPerFrame
        val out = ShortArray(samples)
        val ret = nativeDecode(h, frame, plc, out)
        check(ret >= 0) { "liblc3 decode failed ($ret) for ${config.sampleRateHz} Hz stream." }
        val pcm = FloatArray(samples)
        for (i in 0 until samples) pcm[i] = out[i] / 32768f
        return pcm
    }

    override fun reset() {
        val old = handle
        if (old != 0L) {
            nativeDestroy(old)
            handle = 0L
        }
        val created = nativeCreate(config.frameDurationUs, config.sampleRateHz)
        check(created != 0L) {
            "liblc3 decoder setup failed for ${config.sampleRateHz} Hz / ${config.frameDurationUs} us."
        }
        handle = created
    }

    protected fun finalize() {
        val old = handle
        if (old != 0L) {
            nativeDestroy(old)
            handle = 0L
        }
    }

    private external fun nativeCreate(frameDurationUs: Int, sampleRateHz: Int): Long

    private external fun nativeDestroy(handle: Long)

    /** Returns 0 on success, 1 when PLC operated, -1 on error. */
    private external fun nativeDecode(handle: Long, frame: ByteArray, plc: Boolean, out: ShortArray): Int
}
