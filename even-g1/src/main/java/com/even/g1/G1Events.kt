package com.even.g1

/** High-level events decoded from inbound NUS notifications. */
public sealed interface G1Event {
    public val side: ArmSide

    /** Temple tap with tap count 1..3. */
    public data class Tap(override val side: ArmSide, val count: Int) : G1Event

    public data class LongPressStart(override val side: ArmSide) : G1Event
    public data class LongPressEnd(override val side: ArmSide) : G1Event
    public data class DoubleTapAction(override val side: ArmSide) : G1Event

    public data class QuickNotePress(
        override val side: ArmSide,
        val seq: Int,
        val variant: Variant,
        val records: List<QuickNoteReleaseRecord>,
    ) : G1Event {
        public enum class Variant { SINGLE, LIST }
    }

    public data class HeadTilt(override val side: ArmSide, val direction: Direction) : G1Event {
        public enum class Direction { UP, DOWN }
    }

    public data class WearState(override val side: ArmSide, val worn: Boolean) : G1Event
    public data class CaseState(override val side: ArmSide, val docked: Boolean, val lidOpen: Boolean) : G1Event
    public data class ChargingState(override val side: ArmSide, val charging: Boolean) : G1Event
    public data class CaseChargingState(override val side: ArmSide, val charging: Boolean) : G1Event
    public data class CaseBattery(override val side: ArmSide, val percent: Int) : G1Event

    public data class Battery(
        override val side: ArmSide,
        val percent: Int,
        val deviceInfo: G1DeviceInfo? = null,
    ) : G1Event

    public data class SilentMode(override val side: ArmSide, val enabled: Boolean) : G1Event
    public data class Brightness(override val side: ArmSide, val level: Int, val auto: Boolean? = null) : G1Event
    public data class DisplayPosition(override val side: ArmSide, val height: Int, val depth: Int, val raw: ByteArray) : G1Event {
        override fun equals(other: Any?): Boolean = other is DisplayPosition &&
            side == other.side && height == other.height && depth == other.depth && raw.contentEquals(other.raw)

        override fun hashCode(): Int = side.hashCode() * 31 + height * 17 + depth
    }

    public data class SystemStatus(override val side: ArmSide, val idle: Boolean, val screenId: Int, val raw: ByteArray) : G1Event {
        override fun equals(other: Any?): Boolean = other is SystemStatus &&
            side == other.side && idle == other.idle && screenId == other.screenId && raw.contentEquals(other.raw)

        override fun hashCode(): Int = side.hashCode() * 31 + screenId
    }

    public data class SerialNumber(
        override val side: ArmSide,
        val kind: Kind,
        val serial: String,
        val raw: ByteArray,
    ) : G1Event {
        public enum class Kind { GLASSES, DEVICE }

        override fun equals(other: Any?): Boolean = other is SerialNumber &&
            side == other.side && kind == other.kind && serial == other.serial

        override fun hashCode(): Int = serial.hashCode()
    }

    public data class HardwareSetting(override val side: ArmSide, val sub: Int, val value: Int) : G1Event
    public data class Readback(override val side: ArmSide, val opcode: Int, val payload: ByteArray) : G1Event {
        override fun equals(other: Any?): Boolean = other is Readback &&
            side == other.side && opcode == other.opcode && payload.contentEquals(other.payload)

        override fun hashCode(): Int = opcode * 31 + payload.size
    }

    /** Continuous LC3 microphone audio frame (`0xF1`). */
    public data class AudioData(
        override val side: ArmSide,
        val seq: Int,
        val data: ByteArray,
        val timestampMs: Long,
    ) : G1Event {
        override fun equals(other: Any?): Boolean = other is AudioData &&
            side == other.side && seq == other.seq && data.contentEquals(other.data)

        override fun hashCode(): Int = seq * 31 + data.size
    }

    /** Opcode ACK (`0xC9` success / `0xCA` failure). */
    public data class Ack(override val side: ArmSide, val opcode: Int, val ok: Boolean) : G1Event
}

/** Raw inbound notification. */
public data class G1RawPacket(
    val side: ArmSide,
    val opcode: Int,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is G1RawPacket &&
        side == other.side && opcode == other.opcode && payload.contentEquals(other.payload)

    override fun hashCode(): Int = opcode * 31 + payload.size
}
