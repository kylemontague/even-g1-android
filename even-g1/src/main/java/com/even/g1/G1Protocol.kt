package com.even.g1

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure packet builders for the Even Realities G1 Nordic UART protocol.
 * A faithful Kotlin port of `protocol.ts` from `even-g1-web`.
 */
public object G1Protocol {

    private const val MAX_TEXT_CHUNK_BYTES = 180
    private const val MAX_NOTIFICATION_CHUNK_BYTES = 176
    private const val MAX_WHITELIST_CHUNK_BYTES = 177
    private const val BMP_PACKET_PAYLOAD_BYTES = 194
    private val BMP_STORAGE_ADDRESS = byteArrayOf(0x00, 0x1c, 0x00, 0x00)
    private const val NAV_MAP_CHUNK_BYTES = 185

    private const val TELEPROMPTER_MAX_BYTES = 512
    private const val TELEPROMPTER_CHUNK_BYTES = 170

    private val READBACK_GENERIC_OPCODES = setOf(
        0x2a, 0x2d, 0x2e, 0x32, 0x35, 0x36, 0x37, 0x38, 0x3a, 0x3c, 0x3d, 0x3e,
    )

    // ------------------------------------------------------------------
    // Generic helpers
    // ------------------------------------------------------------------

    public fun truncateUtf8(text: String, maxBytes: Int): ByteArray =
        G1Text.truncateUtf8(text, maxBytes)

    public fun chunkUtf8Bytes(bytes: ByteArray, maxChunkBytes: Int): List<ByteArray> =
        G1Text.chunkUtf8Bytes(bytes, maxChunkBytes)

    private fun clampUint8Page(value: Int): Int = value.coerceIn(1, 255)

    // ------------------------------------------------------------------
    // Name helpers
    // ------------------------------------------------------------------

    public fun isEvenG1DeviceName(name: String?): Boolean = G1Text.isEvenG1DeviceName(name)

    public fun detectSideFromName(name: String?): ArmSide? = G1Text.detectSideFromName(name)

    public fun parseChannelFromName(name: String?): String? = G1Text.parseChannelFromName(name)

    // ------------------------------------------------------------------
    // Core packets
    // ------------------------------------------------------------------

    /** Builds chunked `0x4E` text packets for a single screen/page. */
    public fun buildTextPackets(
        text: String,
        seq: Int,
        mode: TextDisplayMode,
        currentPage: Int,
        totalPages: Int,
    ): List<ByteArray> {
        val chunks = chunkUtf8Bytes(text.encodeToByteArray(), MAX_TEXT_CHUNK_BYTES)
        require(chunks.size <= 255) { "Text page exceeds maximum protocol payload size (255 BLE packets)." }
        val totalPackages = chunks.size
        val screenByte = mode.byte
        val page = clampUint8Page(currentPage)
        val pages = clampUint8Page(totalPages)

        return chunks.mapIndexed { idx, chunk ->
            val packet = ByteArray(9 + chunk.size)
            packet[0] = Opcodes.SEND_TEXT.toByte()
            packet[1] = seq.toByte()
            packet[2] = totalPackages.toByte()
            packet[3] = idx.toByte()
            packet[4] = screenByte.toByte()
            packet[5] = 0x00
            packet[6] = 0x00
            packet[7] = page.toByte()
            packet[8] = pages.toByte()
            chunk.copyInto(packet, 9)
            packet
        }
    }

    public fun buildInitPacket(): ByteArray = byteArrayOf(Opcodes.INIT.toByte(), 0x01)

    public fun buildHeartbeatPacket(seq: Int): ByteArray {
        val s = seq.toByte()
        return byteArrayOf(Opcodes.HEARTBEAT.toByte(), 0x06, 0x00, s, 0x04, s)
    }

    public fun buildClearPacket(): ByteArray = byteArrayOf(Opcodes.CLEAR_EXIT.toByte())

    public fun buildBrightnessPacket(level: Int, auto: Boolean = false): ByteArray {
        val clamped = level.coerceIn(0, 42)
        return byteArrayOf(Opcodes.BRIGHTNESS.toByte(), clamped.toByte(), if (auto) 0x01 else 0x00)
    }

    public fun buildSilentModePacket(enabled: Boolean): ByteArray =
        byteArrayOf(Opcodes.SILENT_MODE.toByte(), (if (enabled) 0x0c else 0x0a).toByte())

    public fun buildSilentModeQueryPacket(): ByteArray =
        byteArrayOf(Opcodes.SILENT_MODE_QUERY.toByte())

    public fun buildBatteryQueryPacket(): ByteArray =
        byteArrayOf(Opcodes.BATTERY.toByte(), 0x01)

    public fun buildUnpairPacket(): ByteArray = byteArrayOf(Opcodes.UNPAIR.toByte())

    public fun buildWearDetectionPacket(enabled: Boolean): ByteArray =
        byteArrayOf(Opcodes.WEAR_DETECTION.toByte(), (if (enabled) 0x01 else 0x00).toByte())

    public fun buildMicControlPacket(enabled: Boolean): ByteArray =
        byteArrayOf(Opcodes.MIC_CONTROL.toByte(), (if (enabled) 0x01 else 0x00).toByte())

    public fun buildHeadUpAnglePacket(angle: Int): ByteArray =
        byteArrayOf(Opcodes.HEADUP_ANGLE.toByte(), angle.coerceIn(0, 60).toByte(), 0x01)

    public fun buildHeadUpModePacket(mode: HeadUpMode): ByteArray =
        byteArrayOf(Opcodes.HEADUP_MODE.toByte(), 0x06, 0x00, 0x00, 0x03, mode.byte.toByte())

    public fun buildDoubleTapActionPacket(action: DoubleTapAction, seq: Int = 0): ByteArray =
        byteArrayOf(
            Opcodes.SETTINGS.toByte(), 0x06, 0x00, seq.toByte(), 0x05, action.byte.toByte(),
        )

    public fun buildLongPressEnablePacket(enabled: Boolean, seq: Int = 0): ByteArray =
        byteArrayOf(
            Opcodes.SETTINGS.toByte(), 0x06, 0x00, seq.toByte(), 0x07,
            (if (enabled) 0x01 else 0x00).toByte(),
        )

    public fun buildHeadUpMicDisablePacket(disabled: Boolean, seq: Int = 0): ByteArray =
        byteArrayOf(
            Opcodes.SETTINGS.toByte(), 0x06, 0x00, seq.toByte(), 0x08,
            (if (disabled) 0x01 else 0x00).toByte(),
        )

    public fun buildBrightnessQueryPacket(): ByteArray =
        byteArrayOf(Opcodes.BRIGHTNESS_QUERY.toByte())

    public fun buildDisplayPositionQueryPacket(): ByteArray =
        byteArrayOf(Opcodes.DISPLAY_POSITION_QUERY.toByte())

    public fun buildSystemStatusQueryPacket(): ByteArray =
        byteArrayOf(Opcodes.SYSTEM_STATUS_QUERY.toByte())

    public fun buildSerialNumberQueryPacket(kind: SerialKind = SerialKind.GLASSES): ByteArray =
        byteArrayOf(
            (if (kind == SerialKind.DEVICE) Opcodes.DEVICE_SN_QUERY else Opcodes.GLASSES_SN_QUERY).toByte(),
        )

    public fun buildDeviceInfoQueryPacket(platform: Platform = Platform.ANDROID): ByteArray =
        byteArrayOf(Opcodes.BATTERY.toByte(), (if (platform == Platform.IOS) 0x02 else 0x01).toByte())

    public fun buildHardwareSettingQueryPacket(sub: Int): ByteArray =
        byteArrayOf(Opcodes.HARDWARE_SETTING_QUERY.toByte(), sub.toByte())

    public fun buildReadbackQueryPacket(opcode: Int): ByteArray = byteArrayOf(opcode.toByte())

    public enum class SerialKind { GLASSES, DEVICE }

    public enum class Platform { ANDROID, IOS }

    // ------------------------------------------------------------------
    // Dashboard / settings
    // ------------------------------------------------------------------

    /** Builds `0x26 0x08` display geometry packet (height `0..8`, depth `1..9`). */
    public fun buildDisplayPositionPacket(height: Int, depth: Int, preview: Boolean, seq: Int = 0): ByteArray =
        byteArrayOf(
            Opcodes.SETTINGS.toByte(), 0x08, 0x00, seq.toByte(), 0x02,
            (if (preview) 0x01 else 0x00).toByte(),
            height.coerceIn(0, 8).toByte(),
            depth.coerceIn(1, 9).toByte(),
        )

    /** Builds `0x26 0x07` dashboard show/hide packet at position `0..8`. */
    public fun buildDashboardVisibilityPacket(visible: Boolean, position: Int = 0, seq: Int = 1): ByteArray =
        byteArrayOf(
            Opcodes.SETTINGS.toByte(), 0x07, 0x00, seq.toByte(), 0x02,
            (if (visible) 0x01 else 0x00).toByte(),
            position.coerceIn(0, 8).toByte(),
        )

    /**
     * Builds `0x06 0x16` 22-byte time and weather sync packet.
     * Encodes local epoch seconds (uint32 LE) and milliseconds (int64 LE) plus weather/format flags.
     */
    public fun buildDashboardTimeSyncPacket(options: DashboardSyncOptions = DashboardSyncOptions(), seq: Int = 0): ByteArray {
        val utcMs = options.dateMs ?: System.currentTimeMillis()
        val localOffsetMs = TimeZone.getDefault().getOffset(utcMs).toLong()
        val localMs = utcMs + localOffsetMs
        val localSec = Math.floorDiv(localMs, 1000L)

        val weatherIcon = (options.weatherIcon ?: 0).coerceIn(0, 255)
        val temp = (options.temperature ?: 0).coerceIn(-128, 127)

        val packet = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        packet.put(Opcodes.DASHBOARD_SYNC.toByte())
        packet.put(0x16)
        packet.put(0x00)
        packet.put(seq.toByte())
        packet.put(0x01)
        packet.putInt(localSec.toInt())
        packet.putLong(localMs)
        packet.put(weatherIcon.toByte())
        packet.put(temp.toByte())
        packet.put((if (options.fahrenheit) 0x01 else 0x00).toByte())
        packet.put((if (options.time12h) 0x01 else 0x00).toByte())
        packet.put(0x02)
        return packet.array()
    }

    /** Builds `0x06 sub 0x03` dashboard calendar/schedule widget packet (up to 8 records). */
    public fun buildDashboardSchedulePacket(
        records: List<DashboardScheduleItem>,
        options: DashboardWidgetOptions = DashboardWidgetOptions(),
        seq: Int = 0,
    ): ByteArray {
        val safeRecords = records.take(8)
        val body = mutableListOf<Int>().apply {
            add(seq and 0xff)
            add(0x03); add(0x01); add(0x00); add(0x01); add(0x00)
            add(options.displayMode and 0xff)
            add(options.area and 0xff)
            add(0x03)
            add(safeRecords.size and 0xff)
        }
        for (record in safeRecords) {
            appendTlv(body, 0x01, record.title, 64)
            appendTlv(body, 0x02, record.time, 32)
            appendTlv(body, 0x03, record.location, 64)
        }
        return frameWithLength(Opcodes.DASHBOARD_SYNC, body)
    }

    /** Builds `0x06 sub 0x04` dashboard stocks widget packet (up to 4 items). */
    public fun buildDashboardStocksPacket(
        items: List<DashboardStockItem>,
        options: DashboardWidgetOptions = DashboardWidgetOptions(),
        seq: Int = 0,
    ): ByteArray {
        val safeItems = items.take(4)
        val body = mutableListOf<Int>().apply {
            add(seq and 0xff)
            add(0x04); add(0x01); add(0x00); add(0x01); add(0x00)
            add(options.displayMode and 0xff)
            add(options.area and 0xff)
            add(0x02)
            add(safeItems.size and 0xff)
        }
        for (item in safeItems) {
            appendTlv(body, 0x01, item.code, 32)
            appendTlv(body, 0x02, item.company, 64)
            appendTlv(body, 0x03, item.price, 16)
            appendTlv(body, 0x04, item.change, 16)
            appendTlv(body, 0x05, item.rate, 16)
        }
        return frameWithLength(Opcodes.DASHBOARD_SYNC, body)
    }

    /** Builds `0x06 sub 0x06` dashboard layout mode packet (`dispMode`, `area`). */
    public fun buildDashboardLayoutPacket(displayMode: Int, area: Int = 0, seq: Int = 0): ByteArray =
        byteArrayOf(
            Opcodes.DASHBOARD_SYNC.toByte(), 0x07, 0x00, seq.toByte(), 0x06,
            displayMode.toByte(), area.toByte(),
        )

    /** Builds `0x07` native firmware countdown timer packet (`0x07 <u32 LE seconds> <enable>`). */
    public fun buildHardwareCountdownPacket(seconds: Long, enabled: Boolean = true): ByteArray {
        val secs = seconds.coerceIn(0, 0xffffffffL)
        val packet = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
        packet.put(Opcodes.COUNTDOWN_TIMER.toByte())
        packet.putInt(secs.toInt())
        packet.put((if (enabled) 0x01 else 0x00).toByte())
        return packet.array()
    }

    /** Builds `0x4F` notification auto-display dwell-time configuration packet. */
    public fun buildNotificationAutoDisplayPacket(mode: Int, staySeconds: Int = 5): ByteArray =
        byteArrayOf(
            Opcodes.NOTIFICATION_AUTO_DISPLAY.toByte(),
            mode.toByte(),
            staySeconds.coerceIn(0, 255).toByte(),
        )

    // ------------------------------------------------------------------
    // Notifications & whitelist
    // ------------------------------------------------------------------

    private fun jsonEscape(s: String): String = buildString(s.length + 2) {
        append('"')
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(Locale.ROOT, c.code)) else append(c)
            }
        }
        append('"')
    }

    private fun formatLocalTimestamp(epochMs: Long): String {
        val cal = Calendar.getInstance()
        cal.timeInMillis = epochMs
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return sdf.format(Date(cal.timeInMillis))
    }

    /** Builds chunked `0x4B` notification packets (176-byte UTF-8 JSON payload per packet). */
    public fun buildNotificationPackets(notification: G1Notification, notifyId: Int = 0): List<ByteArray> {
        val timeSec = Math.floorDiv(notification.timestampMs, 1000L)
        val msgId = notification.msgId ?: timeSec
        val json = buildString {
            append("{\"ncs_notification\":{\"msg_id\":")
            append(msgId)
            append(",\"type\":1,\"app_identifier\":")
            append(jsonEscape(notification.appIdentifier))
            append(",\"title\":")
            append(jsonEscape(notification.title))
            append(",\"subtitle\":")
            append(jsonEscape(notification.subtitle))
            append(",\"message\":")
            append(jsonEscape(notification.message))
            append(",\"time_s\":")
            append(timeSec)
            append(",\"date\":")
            append(jsonEscape(formatLocalTimestamp(notification.timestampMs)))
            append(",\"display_name\":")
            append(jsonEscape(notification.displayName))
            append("},\"type\":\"Add\"}")
        }
        val chunks = chunkUtf8Bytes(json.encodeToByteArray(), MAX_NOTIFICATION_CHUNK_BYTES)
        require(chunks.size <= 255) { "Notification JSON exceeds maximum 255-packet BLE payload size." }
        val total = chunks.size
        val idByte = notifyId.toByte()
        return chunks.mapIndexed { idx, chunk ->
            val packet = ByteArray(4 + chunk.size)
            packet[0] = Opcodes.NOTIFICATION.toByte()
            packet[1] = idByte
            packet[2] = total.toByte()
            packet[3] = idx.toByte()
            chunk.copyInto(packet, 4)
            packet
        }
    }

    /** Builds chunked `0x04` app notification whitelist packets (177-byte chunks). */
    public fun buildWhitelistPackets(apps: List<AppWhitelistEntry>): List<ByteArray> {
        val json = buildString {
            append("{\"calendar_enable\":true,\"call_enable\":true,\"msg_enable\":true,\"ios_mail_enable\":true,\"app\":{\"list\":[")
            apps.forEachIndexed { i, entry ->
                if (i > 0) append(',')
                append("{\"id\":")
                append(jsonEscape(entry.id))
                append(",\"name\":")
                append(jsonEscape(entry.name))
                append('}')
            }
            append("],\"enable\":true}}")
        }
        val chunks = chunkUtf8Bytes(json.encodeToByteArray(), MAX_WHITELIST_CHUNK_BYTES)
        require(chunks.size <= 255) { "Whitelist JSON exceeds maximum 255-packet BLE payload size." }
        val total = chunks.size
        return chunks.mapIndexed { idx, chunk ->
            val packet = ByteArray(3 + chunk.size)
            packet[0] = Opcodes.WHITELIST.toByte()
            packet[1] = total.toByte()
            packet[2] = idx.toByte()
            chunk.copyInto(packet, 3)
            packet
        }
    }

    // ------------------------------------------------------------------
    // Quick notes
    // ------------------------------------------------------------------

    /** Builds `0x1E` command packet to add or update one of the 4 persistent Quick Note slots. */
    public fun buildQuickNoteAddPacket(
        slot: Int,
        title: String,
        text: String,
        versionByte: Int = (System.currentTimeMillis() / 1000).toInt() and 0xff,
    ): ByteArray {
        require(slot in 1..4) { "Invalid quick note slot: $slot. Expected integer 1..4." }
        val titleBytes = title.encodeToByteArray()
        val textBytes = text.encodeToByteArray()
        require(titleBytes.size <= 255 && textBytes.size <= 255) {
            "Quick note title and text must each be <= 255 UTF-8 bytes."
        }
        val packet = ByteArray(12 + titleBytes.size + 2 + textBytes.size)
        var p = 0
        packet[p++] = Opcodes.QUICK_NOTE.toByte()
        packet[p++] = (1 + 1 + 5 + 1 + 1 + 1 + titleBytes.size + 1 + 1 + textBytes.size + 2).toByte()
        packet[p++] = 0x00
        packet[p++] = versionByte.toByte()
        packet[p++] = 0x03
        packet[p++] = 0x01
        packet[p++] = 0x00
        packet[p++] = 0x01
        packet[p++] = 0x00
        packet[p++] = slot.toByte()
        packet[p++] = 0x01
        packet[p++] = titleBytes.size.toByte()
        titleBytes.copyInto(packet, p); p += titleBytes.size
        packet[p++] = textBytes.size.toByte()
        packet[p++] = 0x00
        textBytes.copyInto(packet, p)
        return packet
    }

    /** Builds `0x1E` 16-byte command packet to clear a persistent Quick Note slot (`1..4`). */
    public fun buildQuickNoteDeletePacket(slot: Int): ByteArray {
        require(slot in 1..4) { "Invalid quick note slot: $slot. Expected integer 1..4." }
        return byteArrayOf(
            0x1e, 0x10, 0x00, 0xe0.toByte(), 0x03, 0x01, 0x00, 0x01, 0x00,
            slot.toByte(), 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
        )
    }

    // ------------------------------------------------------------------
    // Live text
    // ------------------------------------------------------------------

    /** Builds `0x50` master-only dashboard-state probe sent before opening a live `0x52` session. */
    public fun buildLiveTextDashboardProbePacket(): ByteArray =
        byteArrayOf(Opcodes.DASHBOARD_STATE.toByte(), 0x06, 0x00, 0x00, 0x01, 0x01)

    /** Builds `0x52` live-streaming text initialization packet. */
    public fun buildLiveTextInitPacket(): ByteArray =
        byteArrayOf(Opcodes.LIVE_TEXT.toByte(), 0x06, 0x00, 0x00, 0x01, 0x01)

    /** Builds `0x53` live-streaming text session keepalive packet (resets firmware 30s timeout). */
    public fun buildLiveTextKeepalivePacket(seq: Int = 0): ByteArray =
        byteArrayOf(Opcodes.LIVE_TEXT_KEEPALIVE.toByte(), 0x06, 0x00, seq.toByte(), 0x03, 0x00)

    /**
     * Builds the 2-packet `0x52` live streaming update (line 1 marker + line 2 visible window).
     * Keeps only the trailing [visibleRows] wrapped lines so text scrolls smoothly upward.
     */
    public fun buildLiveTextPackets(
        text: String,
        seq: Int = 0,
        options: LiveTextOptions = LiveTextOptions(),
    ): LiveTextResult {
        val charsPerLine = options.charsPerLine.coerceAtLeast(1)
        val visibleRows = options.visibleRows.coerceAtLeast(1)
        val flags = options.flags and 0xff

        val wrapped = G1Text.wrapLines(text, charsPerLine)
        val visibleLines = wrapped.takeLast(visibleRows)
        val visibleText = visibleLines.joinToString("\n")
        val textBytes = truncateUtf8(visibleText, 480)

        val s1 = seq and 0xff
        val s2 = (seq + 1) and 0xff

        val line1 = byteArrayOf(
            Opcodes.LIVE_TEXT.toByte(), 0x0e, 0x00, s1.toByte(), 0x02, 0x02, 0x00, 0x01,
            0x00, 0x00, 0x00, 0x00, 0x0a, 0x0a,
        )

        val total2 = 13 + textBytes.size
        val line2 = ByteArray(total2)
        line2[0] = Opcodes.LIVE_TEXT.toByte()
        line2[1] = total2.toByte()
        line2[2] = (total2 shr 8).toByte()
        line2[3] = s2.toByte()
        line2[4] = 0x02
        line2[5] = 0x02
        line2[6] = 0x00
        line2[7] = 0x02
        line2[8] = 0x00
        line2[9] = flags.toByte()
        line2[10] = 0x00
        line2[11] = 0x00
        textBytes.copyInto(line2, 12)
        line2[total2 - 1] = 0x0a

        return LiveTextResult(
            packets = listOf(line1, line2),
            nextSeq = (seq + 2) and 0xff,
            visibleText = visibleText,
        )
    }

    public data class LiveTextResult(
        val packets: List<ByteArray>,
        val nextSeq: Int,
        val visibleText: String,
    )

    // ------------------------------------------------------------------
    // Navigation
    // ------------------------------------------------------------------

    private fun frameNavPacket(body: IntArray): ByteArray {
        val total = 3 + body.size
        val packet = ByteArray(total)
        packet[0] = Opcodes.NAVIGATION.toByte()
        packet[1] = total.toByte()
        packet[2] = (total shr 8).toByte()
        for (i in body.indices) {
            packet[3 + i] = body[i].toByte()
        }
        return packet
    }

    public fun buildNavInitPacket(seq: Int): ByteArray = frameNavPacket(intArrayOf(seq and 0xff, 0x00, 0x01))

    public fun buildNavSyncPacket(seq: Int): ByteArray = frameNavPacket(intArrayOf(seq and 0xff, 0x04, 0x01))

    public fun buildNavExitPacket(seq: Int): ByteArray = frameNavPacket(intArrayOf(seq and 0xff, 0x05, 0x01))

    public fun buildNavArrivedPacket(seq: Int, prompt: String = "Arrived", status: Int = 2): ByteArray {
        val promptBytes = truncateUtf8(prompt, 63)
        val body = mutableListOf<Int>()
        body.add(seq and 0xff)
        body.add(0x06)
        body.add(status and 0xff)
        for (b in promptBytes) body.add(b.toInt() and 0xff)
        return frameNavPacket(body.toIntArray())
    }

    /** Builds `0x0A` `TRIP_STATUS` packet with firmware-bounded NUL-terminated UTF-8 fields. */
    public fun buildNavTripStatusPacket(seq: Int, info: NavigationInfo): ByteArray {
        val x = info.x.coerceIn(0, 0xffff)
        val y = info.y.coerceIn(0, 0xffff)

        val timeBytes = truncateUtf8(info.timeRemaining, 23)
        val distBytes = truncateUtf8(info.distanceRemaining, 23)
        val roadBytes = truncateUtf8(info.roadName, 63)
        val turnBytes = truncateUtf8(info.turnDistance, 23)
        val speedBytes = truncateUtf8(info.speed, 23)

        val body = mutableListOf<Int>()
        body.add(seq and 0xff)
        body.add(0x01)
        body.add(info.direction.byte)
        body.add(x and 0xff)
        body.add((x shr 8) and 0xff)
        body.add(y and 0xff)
        body.add((y shr 8) and 0xff)
        for (arr in listOf(timeBytes, distBytes, roadBytes, turnBytes, speedBytes)) {
            for (b in arr) body.add(b.toInt() and 0xff)
            body.add(0x00)
        }
        return frameNavPacket(body.toIntArray())
    }

    /** Generates RLE zero-filled mini-map (4,624 zero bytes = 1 packet). */
    public fun buildNavBlankMiniMap(): ByteArray {
        val out = mutableListOf<Int>()
        var remaining = 4624
        while (remaining > 0) {
            out.add(if (remaining > 255) 255 else remaining)
            out.add(0x00)
            remaining -= 255
        }
        val bytes = ByteArray(out.size)
        for (i in out.indices) bytes[i] = out[i].toByte()
        return bytes
    }

    /** Generates raw 16,592-byte zeroed panoramic map payload for blank navigation sessions. */
    public fun buildNavBlankPanoramicMap(): ByteArray = ByteArray(16592)

    /** Builds `0x0A` `MAP_OVERVIEW` (`0x02`) packets in 185-byte chunks (1-based `idx16`). */
    public fun buildNavMiniMapPackets(seqStart: Int, wireBytes: ByteArray): NavMapResult {
        val totalChunks = maxOf(1, (wireBytes.size + NAV_MAP_CHUNK_BYTES - 1) / NAV_MAP_CHUNK_BYTES)
        val packets = mutableListOf<ByteArray>()
        var seq = seqStart and 0xff
        for (i in 0 until totalChunks) {
            val start = i * NAV_MAP_CHUNK_BYTES
            val chunk = wireBytes.copyOfRange(start, minOf(start + NAV_MAP_CHUNK_BYTES, wireBytes.size))
            val idx = i + 1
            val body = mutableListOf<Int>()
            body.add(seq)
            body.add(0x02)
            body.add(totalChunks and 0xff)
            body.add((totalChunks shr 8) and 0xff)
            body.add(idx and 0xff)
            body.add((idx shr 8) and 0xff)
            for (b in chunk) body.add(b.toInt() and 0xff)
            packets.add(frameNavPacket(body.toIntArray()))
            seq = (seq + 1) and 0xff
        }
        return NavMapResult(packets, seq)
    }

    /** Builds `0x0A` `PANORAMIC_MAP` (`0x03`) packets in 185-byte chunks (1-based `idx16`). */
    public fun buildNavPanoramicPackets(seqStart: Int, wireBytes: ByteArray): NavMapResult {
        val totalChunks = maxOf(1, (wireBytes.size + NAV_MAP_CHUNK_BYTES - 1) / NAV_MAP_CHUNK_BYTES)
        val packets = mutableListOf<ByteArray>()
        var seq = seqStart and 0xff
        for (i in 0 until totalChunks) {
            val start = i * NAV_MAP_CHUNK_BYTES
            val chunk = wireBytes.copyOfRange(start, minOf(start + NAV_MAP_CHUNK_BYTES, wireBytes.size))
            val idx = i + 1
            val body = mutableListOf<Int>()
            body.add(seq)
            body.add(0x03)
            body.add(totalChunks and 0xff)
            body.add((totalChunks shr 8) and 0xff)
            body.add(idx and 0xff)
            body.add((idx shr 8) and 0xff)
            body.add(0x00)
            for (b in chunk) body.add(b.toInt() and 0xff)
            packets.add(frameNavPacket(body.toIntArray()))
            seq = (seq + 1) and 0xff
        }
        return NavMapResult(packets, seq)
    }

    public data class NavMapResult(val packets: List<ByteArray>, val nextSeq: Int)

    // ------------------------------------------------------------------
    // Native teleprompter
    // ------------------------------------------------------------------

    private fun frameTeleprompterChunkedPackets(
        actionId: Int,
        b9: Int,
        b10: Int,
        b11: Int,
        text: String,
        seq: Int,
        timestampMs: Long,
    ): List<ByteArray> {
        val safeBytes = truncateUtf8(text, TELEPROMPTER_MAX_BYTES)
        val chunks =
            if (safeBytes.isNotEmpty()) chunkUtf8Bytes(safeBytes, TELEPROMPTER_CHUNK_BYTES)
            else listOf(ByteArray(0))
        val totalChunks = chunks.size

        return chunks.mapIndexed { i, chunk ->
            val chunkIdx = i + 1
            val isFinal = chunkIdx == totalChunks
            val totalLen = 12 + chunk.size + (if (isFinal) 8 else 0)
            val packet = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
            packet.put(Opcodes.TELEPROMPTER.toByte())
            packet.putShort(totalLen.toShort())
            packet.put(seq.toByte())
            packet.put(actionId.toByte())
            packet.putShort(totalChunks.toShort())
            packet.putShort(chunkIdx.toShort())
            packet.put(b9.toByte())
            packet.put(b10.toByte())
            packet.put(b11.toByte())
            packet.put(chunk)
            if (isFinal) {
                packet.putLong(timestampMs)
            }
            packet.array()
        }
    }

    /** Builds `0x09 sub 0x01` native firmware teleprompter init packet(s). */
    public fun buildTeleprompterInitPackets(
        text: String,
        mode: TeleprompterWorkMode = TeleprompterWorkMode.MANUAL,
        countdownSeconds: Int = 0,
        progressPercent: Int = 0,
        timestampMs: Long = System.currentTimeMillis(),
        seq: Int = 0,
    ): List<ByteArray> = frameTeleprompterChunkedPackets(
        actionId = 0x01,
        b9 = countdownSeconds.coerceIn(0, 60),
        b10 = mode.byte and 0x0f,
        b11 = progressPercent.coerceIn(0, 100),
        text = text,
        seq = seq,
        timestampMs = timestampMs,
    )

    /** Builds `0x09 sub 0x02` 16-byte position / progress update packet. */
    public fun buildTeleprompterPositionPacket(
        progressPercent: Int,
        markPosition: Int = 0,
        seq: Int = 0,
        timestampMs: Long = System.currentTimeMillis(),
    ): ByteArray {
        val packet = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        packet.put(Opcodes.TELEPROMPTER.toByte())
        packet.putShort(16)
        packet.put(seq.toByte())
        packet.put(0x02)
        packet.put(progressPercent.coerceIn(0, 100).toByte())
        packet.putShort(markPosition.coerceIn(0, 0xffff).toShort())
        packet.putLong(timestampMs)
        return packet.array()
    }

    /** Builds `0x09 sub 0x03` (or `0x07` highlight) native teleprompter text update packet(s). */
    public fun buildTeleprompterTextPackets(
        text: String,
        options: TeleprompterUpdateOptions = TeleprompterUpdateOptions(),
        seq: Int = 0,
        timestampMs: Long = System.currentTimeMillis(),
    ): List<ByteArray> {
        val mark = options.markPosition ?: 0
        return frameTeleprompterChunkedPackets(
            actionId = if (options.highlight) 0x07 else 0x03,
            b9 = options.progressPercent?.coerceIn(0, 100) ?: 0,
            b10 = mark and 0xff,
            b11 = (mark shr 8) and 0xff,
            text = text,
            seq = seq,
            timestampMs = timestampMs,
        )
    }

    /** Builds `0x09 sub 0x05` native teleprompter exit packet. */
    public fun buildTeleprompterExitPacket(seq: Int = 0): ByteArray =
        byteArrayOf(Opcodes.TELEPROMPTER.toByte(), 0x06, 0x00, seq.toByte(), 0x05, 0x01)

    /** Builds `0x25 sub 0x04` native teleprompter app-sync keepalive packet. */
    public fun buildTeleprompterSyncPacket(seq: Int = 0): ByteArray =
        byteArrayOf(Opcodes.HEARTBEAT.toByte(), 0x06, 0x00, seq.toByte(), 0x04, 0x00)

    // ------------------------------------------------------------------
    // Countdown header helper
    // ------------------------------------------------------------------

    /**
     * Builds a [HeaderLine] that counts down to [targetMs] (or [totalMs] from now).
     * Above [secondsBelowMs] remaining it renders whole minutes (`10min`) re-rendered
     * once per minute; below it renders `m:ss` stepped every [secondsStepSeconds].
     */
    public fun createCountdownHeader(
        targetMs: Long? = null,
        totalMs: Long? = null,
        secondsBelowMs: Long = 180_000,
        secondsStepSeconds: Int = 5,
        finishedText: String = "0:00",
    ): HeaderLine {
        require(targetMs != null || totalMs != null) {
            "createCountdownHeader requires targetMs or totalMs"
        }
        require(secondsBelowMs >= 1000) { "secondsBelowMs must be >= 1000" }
        require(secondsStepSeconds >= 1) { "secondsStepSeconds must be >= 1" }
        val target = targetMs ?: (System.currentTimeMillis() + (totalMs ?: 0))
        val stepSec = maxOf(1, secondsStepSeconds)

        return object : HeaderLine {
            override fun render(): String {
                val remaining = target - System.currentTimeMillis()
                if (remaining <= 0) return finishedText
                if (remaining > secondsBelowMs) {
                    return "${remaining / 60000}min"
                }
                val rawSec = remaining / 1000
                val totalSeconds =
                    if (stepSec > 1) maxOf(stepSec.toLong(), rawSec / stepSec * stepSec) else rawSec
                return "%d:%02d".format(Locale.US, totalSeconds / 60, totalSeconds % 60)
            }

            override fun tickMs(): Long {
                val remaining = target - System.currentTimeMillis()
                if (remaining <= 0) return Long.MAX_VALUE
                return if (remaining > secondsBelowMs) 60_000 else stepSec * 1000L
            }
        }
    }

    // ------------------------------------------------------------------
    // Internal
    // ------------------------------------------------------------------

    private fun appendTlv(out: MutableList<Int>, tag: Int, value: String, maxBytes: Int) {
        val bytes = truncateUtf8(value, maxBytes)
        out.add(tag and 0xff)
        out.add(bytes.size and 0xff)
        for (b in bytes) out.add(b.toInt() and 0xff)
    }

    /** Frames `0x06`-style dashboard packets with a 16-bit little-endian total length. */
    private fun frameWithLength(opcode: Int, body: List<Int>): ByteArray {
        val total = 3 + body.size
        val packet = ByteArray(total)
        packet[0] = opcode.toByte()
        packet[1] = total.toByte()
        packet[2] = (total shr 8).toByte()
        for (i in body.indices) packet[3 + i] = body[i].toByte()
        return packet
    }
}
