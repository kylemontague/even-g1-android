package com.even.g1

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Translates raw NUS RX notifications into high-level [G1Event]s. */
public object InboundDecoder {

    /** Returns the decoded event for an inbound notification, or `null` if not recognized. */
    public fun decode(side: ArmSide, data: ByteArray): G1Event? {
        if (data.size < 2) return null
        val opcode = data[0].toInt() and 0xff
        val sub = data[1].toInt() and 0xff

        if (opcode == Opcodes.MIC_AUDIO && data.size >= 3) {
            return G1Event.AudioData(side, sub, data.copyOfRange(2, data.size), System.currentTimeMillis())
        }

        if (opcode == Opcodes.BMP_CRC && data.size >= 6 &&
            (data[5] == Opcodes.ACK_SUCCESS.toByte() || data[5] == 0xca.toByte())
        ) {
            return G1Event.Ack(side, opcode, data[5] == Opcodes.ACK_SUCCESS.toByte())
        }

        if (opcode == Opcodes.TOUCH_EVENT) {
            return when (sub) {
                0x00 -> G1Event.Tap(side, 2)
                0x01 -> G1Event.Tap(side, 1)
                0x02 -> G1Event.HeadTilt(side, G1Event.HeadTilt.Direction.UP)
                0x03 -> G1Event.HeadTilt(side, G1Event.HeadTilt.Direction.DOWN)
                0x04, 0x05 -> G1Event.Tap(side, 3)
                0x06 -> G1Event.WearState(side, worn = true)
                0x07 -> G1Event.WearState(side, worn = false)
                0x08 -> G1Event.CaseState(side, docked = true, lidOpen = true)
                0x09 -> G1Event.ChargingState(side, data.size >= 3 && data[2] != 0.toByte())
                0x0a ->
                    if (data.size >= 3 && (data[2].toInt() and 0xff) <= 100) {
                        G1Event.Battery(side, data[2].toInt() and 0xff)
                    } else {
                        null
                    }
                0x0b -> G1Event.CaseState(side, docked = true, lidOpen = false)
                0x0e -> G1Event.CaseChargingState(side, data.size >= 3 && data[2] != 0.toByte())
                0x0f ->
                    if (data.size >= 3 && (data[2].toInt() and 0xff) <= 100) {
                        G1Event.CaseBattery(side, data[2].toInt() and 0xff)
                    } else {
                        null
                    }
                0x12 ->
                    if (data.size >= 3) {
                        G1Event.Brightness(side, data[2].toInt() and 0xff)
                    } else {
                        null
                    }
                0x17 -> G1Event.LongPressStart(side)
                0x18 -> G1Event.LongPressEnd(side)
                0x20 -> G1Event.DoubleTapAction(side)
                else -> null
            }
        }

        if (opcode == Opcodes.QUICK_NOTE_RELEASE && data.size >= 7) {
            val frameLen = data[1].toInt() and 0xff
            val seq = data[3].toInt() and 0xff
            if (frameLen == 0x0f && data.size >= 15) {
                val slice = data.copyOfRange(7, 15)
                return G1Event.QuickNotePress(
                    side,
                    seq,
                    G1Event.QuickNotePress.Variant.SINGLE,
                    listOf(QuickNoteReleaseRecord(slot = 1, timestampSec = 0, uidHex = toHexString(slice))),
                )
            }
            val count = data[5].toInt() and 0xff
            val records = mutableListOf<QuickNoteReleaseRecord>()
            val view = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                val offset = 6 + i * 9
                if (offset + 9 > data.size) break
                records.add(
                    QuickNoteReleaseRecord(
                        slot = data[offset].toInt() and 0xff,
                        timestampSec = view.getInt(offset + 1).toLong() and 0xffffffffL,
                        uidHex = toHexString(data.copyOfRange(offset + 5, offset + 9)),
                    ),
                )
            }
            return G1Event.QuickNotePress(side, seq, G1Event.QuickNotePress.Variant.LIST, records)
        }

        if (opcode == Opcodes.BRIGHTNESS_QUERY && data.size >= 4 && sub == 0x65) {
            return G1Event.Brightness(side, data[2].toInt() and 0xff, auto = data[3] != 0.toByte())
        }

        if (opcode == Opcodes.BATTERY && data.size >= 3 && sub == 0x66) {
            val percent = data[2].toInt() and 0xff
            if (percent > 100) return null
            val deviceInfo =
                if (data.size >= 15) {
                    G1DeviceInfo(
                        masterFirmware = "${data[7].toInt() and 0xff}.${data[8].toInt() and 0xff}.${data[9].toInt() and 0xff}",
                        slaveFirmware = "${data[10].toInt() and 0xff}.${data[11].toInt() and 0xff}.${data[12].toInt() and 0xff}",
                        bleFirmware = "${data[13].toInt() and 0xff}.${data[14].toInt() and 0xff}",
                    )
                } else {
                    null
                }
            return G1Event.Battery(side, percent, deviceInfo)
        }

        if (opcode == Opcodes.SILENT_MODE_QUERY && data.size >= 3 && sub == 0x69) {
            if (data[2] == 0x0c.toByte() || data[2] == 0x0a.toByte()) {
                return G1Event.SilentMode(side, enabled = data[2] == 0x0c.toByte())
            }
            return null
        }

        if ((opcode == Opcodes.GLASSES_SN_QUERY || opcode == Opcodes.DEVICE_SN_QUERY) && data.size >= 3) {
            val startIdx =
                if (sub == Opcodes.ACK_SUCCESS || sub == 0x66 || sub == 0x65) 2 else 1
            val serial = decodeAsciiSerial(data.copyOfRange(startIdx, data.size))
            if (serial.isEmpty()) return null
            return G1Event.SerialNumber(
                side,
                if (opcode == Opcodes.DEVICE_SN_QUERY) G1Event.SerialNumber.Kind.DEVICE else G1Event.SerialNumber.Kind.GLASSES,
                serial,
                data.copyOf(),
            )
        }

        if (opcode == Opcodes.SYSTEM_STATUS_QUERY && data.size >= 2) {
            return G1Event.SystemStatus(side, idle = sub == 0x00, screenId = sub, raw = data.copyOf())
        }

        if (opcode == Opcodes.DISPLAY_POSITION_QUERY && data.size >= 3) {
            val hasPrefix = data.size >= 4 &&
                (sub == Opcodes.ACK_SUCCESS || sub == 0x65 || sub == 0x66 || sub == 0x69)
            val height = if (hasPrefix) data[2].toInt() and 0xff else sub
            val depth = if (hasPrefix) data[3].toInt() and 0xff else data[2].toInt() and 0xff
            return G1Event.DisplayPosition(side, height, depth, data.copyOf())
        }

        if (opcode == Opcodes.HARDWARE_SETTING_QUERY && data.size >= 4 && data[2] == Opcodes.ACK_SUCCESS.toByte()) {
            return G1Event.HardwareSetting(side, data[1].toInt() and 0xff, data[3].toInt() and 0xff)
        }

        if (opcode in READBACK_GENERIC_OPCODES_SET) {
            return G1Event.Readback(side, opcode, data.copyOf())
        }

        if (sub == Opcodes.ACK_SUCCESS || sub == 0xca) {
            return G1Event.Ack(side, opcode, sub == Opcodes.ACK_SUCCESS)
        }

        return null
    }

    private val READBACK_GENERIC_OPCODES_SET = setOf(0x2a, 0x2d, 0x2e, 0x32, 0x35, 0x36, 0x37, 0x38, 0x3a, 0x3c, 0x3d, 0x3e)

    private fun decodeAsciiSerial(bytes: ByteArray): String {
        val sb = StringBuilder()
        for (b in bytes) {
            val v = b.toInt() and 0xff
            if (v == 0x00) break
            if (v in 0x20..0x7e) sb.append(v.toChar())
        }
        return sb.toString().trim()
    }

    private fun toHexString(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }
}
