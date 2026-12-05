package com.even.g1

/** Which temple arm of the glasses. */
public enum class ArmSide { LEFT, RIGHT }

/**
 * Screen surface mode used by `0x4E` text packets.
 *
 *  - [STATIC] (`0x71`) single static notice.
 *  - [INTERACTIVE] (`0x51`) paged notes; left/right single taps turn pages.
 *  - [STREAMING] (`0x31`) low-flicker streaming surface; open once, then swap to interactive.
 */
public enum class TextDisplayMode(public val byte: Int) {
    STREAMING(0x31),
    INTERACTIVE(0x51),
    STATIC(0x71),
}

/** Persistent head-up display mode (`0x08`). */
public enum class HeadUpMode(public val byte: Int) {
    DASHBOARD(0x00),
    NONE(0x02),
}

/** Persistent double-tap temple gesture action (`0x26 0x06`). */
public enum class DoubleTapAction(public val byte: Int) {
    NONE(0x00),
    TRANSLATE(0x02),
    TELEPROMPTER(0x03),
    DASHBOARD(0x04),
    TRANSCRIBE(0x05),
}

/** Native firmware teleprompter work mode (`0x09` sub 0x01). */
public enum class TeleprompterWorkMode(public val byte: Int) {
    MANUAL(0x00),
    AUTO(0x01),
    AI(0x02),
}

/** Turn-by-turn navigation direction glyphs (`0x0A` trip status). */
public enum class NavigationDirection(public val byte: Int) {
    STRAIGHT_DOT(0x01),
    STRAIGHT(0x02),
    RIGHT(0x03),
    LEFT(0x04),
    SLIGHT_RIGHT(0x05),
    SLIGHT_LEFT(0x06),
    SHARP_RIGHT(0x07),
    SHARP_LEFT(0x08),
    U_TURN_LEFT(0x09),
    U_TURN_RIGHT(0x0a),
    MERGE(0x0b),
}
