package com.even.g1

/** Connection status across both arms. */
public enum class G1ConnectionStatus { DISCONNECTED, PARTIAL, CONNECTED }

/** Dual-arm connection state snapshot. */
public data class G1ConnectionState(
    val leftConnected: Boolean,
    val rightConnected: Boolean,
) {
    public val status: G1ConnectionStatus
        get() = when {
            leftConnected && rightConnected -> G1ConnectionStatus.CONNECTED
            leftConnected || rightConnected -> G1ConnectionStatus.PARTIAL
            else -> G1ConnectionStatus.DISCONNECTED
        }

    public companion object {
        public val DISCONNECTED: G1ConnectionState = G1ConnectionState(false, false)
    }
}

/**
 * Observable snapshot of the glasses' hardware state, aggregated from device
 * reports and exposed as `EvenG1Client.deviceState: StateFlow<G1DeviceState>`.
 * Fields stay `null` until the corresponding report arrives (e.g. after
 * `syncState()` or a battery query).
 */
public data class G1DeviceState(
    val leftBattery: Int? = null,
    val rightBattery: Int? = null,
    val silentMode: Boolean? = null,
    val brightness: Int? = null,
    val brightnessAuto: Boolean? = null,
    val worn: Boolean? = null,
    val charging: Boolean? = null,
    val docked: Boolean? = null,
    val displayHeight: Int? = null,
    val displayDepth: Int? = null,
) {
    public companion object {
        public val UNKNOWN: G1DeviceState = G1DeviceState()
    }
}

/** A discovered Even G1 device during scanning. */
public data class G1ScanHit(
    val device: android.bluetooth.BluetoothDevice,
    val name: String?,
    val detectedSide: ArmSide?,
)

/** A native NCS notification card (`0x4B`). */
public data class G1Notification(
    val title: String,
    val message: String,
    val subtitle: String = "",
    val appIdentifier: String = "com.even.android",
    val displayName: String = "Android",
    val timestampMs: Long = System.currentTimeMillis(),
    val msgId: Long? = null,
)

/** One entry of the notification app whitelist (`0x04`). */
public data class AppWhitelistEntry(
    val id: String,
    val name: String,
)

/** Options for `0x06 sub 0x01` dashboard time & weather sync. */
public data class DashboardSyncOptions(
    /** Epoch milliseconds to sync. Defaults to now. */
    val dateMs: Long? = null,
    /** Weather icon code, `0..255`. */
    val weatherIcon: Int? = null,
    /** Temperature in degrees Celsius, `-128..127`. */
    val temperature: Int? = null,
    /** `true` for Fahrenheit. */
    val fahrenheit: Boolean = false,
    /** `true` for 12-hour clock. */
    val time12h: Boolean = false,
)

/** A dashboard schedule/calendar widget record (`0x06 sub 0x03`). */
public data class DashboardScheduleItem(
    val title: String,
    val time: String,
    val location: String,
)

/** A dashboard stock ticker card (`0x06 sub 0x04`). */
public data class DashboardStockItem(
    val code: String,
    val company: String,
    val price: String,
    val change: String,
    val rate: String,
)

/** Widget layout options shared by dashboard widget packets. */
public data class DashboardWidgetOptions(
    val displayMode: Int = 0,
    val area: Int = 0,
)

/** Turn-by-turn navigation card content (`0x0A` trip status). */
public data class NavigationInfo(
    val direction: NavigationDirection = NavigationDirection.STRAIGHT_DOT,
    val timeRemaining: String = "",
    val distanceRemaining: String = "",
    val roadName: String = "",
    val turnDistance: String = "",
    val speed: String = "",
    val x: Int = 244,
    val y: Int = 68,
)

/** Options for the native incremental live-text channel (`0x52`). */
public data class LiveTextOptions(
    val charsPerLine: Int = 43,
    val visibleRows: Int = 3,
    val flags: Int = 0x00,
    val clearFirst: Boolean = true,
    val initDelayMs: Long = 120,
    val keepaliveIntervalMs: Long = 5000,
)

/** Options for scrolling/teleprompter-style text (`0x31` + `0x51` swap). */
public data class ScrollingTextOptions(
    val charsPerLine: Int = 40,
    val linesPerPage: Int = 5,
    val lineIntervalMs: Long = 1400,
    val loop: Boolean = false,
    val autoAdvance: Boolean = true,
    /** Optional fixed header line rendered above the scrolling body. */
    val headerLine: HeaderLine? = null,
)

/** Options for paginated notes (`0x51`). */
public data class PaginatedTextOptions(
    val charsPerLine: Int = 40,
    val linesPerPage: Int = 5,
    val bindTouchNavigation: Boolean = true,
)

/** Options for static notices (`0x71`). */
public data class StaticTextOptions(
    val mode: TextDisplayMode = TextDisplayMode.STATIC,
    val charsPerLine: Int = 40,
    val linesPerPage: Int = 5,
)

/** Options for the native firmware teleprompter (`0x09`). */
public data class NativeTeleprompterOptions(
    val mode: TeleprompterWorkMode = TeleprompterWorkMode.MANUAL,
    val countdownSeconds: Int = 0,
    val progressPercent: Int = 0,
    val talkDurationMs: Long = 0,
    val clearFirst: Boolean = true,
    val initDelayMs: Long = 100,
    val syncIntervalMs: Long = 4000,
    val progressIntervalMs: Long = 2000,
    val onProgress: ((TeleprompterProgress) -> Unit)? = null,
)

/** Talk progress reported by the native teleprompter controller. */
public data class TeleprompterProgress(
    val progressPercent: Int,
    val elapsedMs: Long,
    val remainingMs: Long,
)

/** Options for updating native teleprompter text (`0x09` sub 0x03/0x07). */
public data class TeleprompterUpdateOptions(
    val highlight: Boolean = false,
    val progressPercent: Int? = null,
    val markPosition: Int? = null,
)

/** 1-bit BMP encode options. */
public data class BmpEncodeOptions(
    val threshold: Int = 128,
    val alphaThreshold: Int = 128,
    val dither: Boolean = true,
    val invert: Boolean = false,
    val offsetY: Int = 0,
)

/** Fit mode when scaling an arbitrary image onto the 576x136 canvas. */
public enum class BmpFitMode { CONTAIN, COVER, STRETCH }

/** Options for `showBitmap`. */
public data class BmpSendOptions(
    val fit: BmpFitMode = BmpFitMode.CONTAIN,
    val padding: Int = 12,
    val offsetY: Int = 12,
    val threshold: Int = 128,
    val alphaThreshold: Int = 128,
    val dither: Boolean = true,
    val invert: Boolean = false,
    val packetDelayMs: Long = 8,
    val onProgress: ((BmpProgress) -> Unit)? = null,
)

/** Bitmap streaming progress reported per arm. */
public data class BmpProgress(
    val side: ArmSide,
    val sentPackets: Int,
    val totalPackets: Int,
    val percent: Int,
)

/** Firmware revision info decoded from full `0x2C` battery frames. */
public data class G1DeviceInfo(
    val masterFirmware: String,
    val slaveFirmware: String,
    val bleFirmware: String,
)

/** A quick-note NFC/UID release record decoded from `0x21` frames. */
public data class QuickNoteReleaseRecord(
    val slot: Int,
    val timestampSec: Long,
    val uidHex: String,
)
