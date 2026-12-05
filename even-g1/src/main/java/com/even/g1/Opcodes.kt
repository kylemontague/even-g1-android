package com.even.g1

/** G1 BLE protocol opcodes and sub-opcode constants (see protocol.ts). */
public object Opcodes {
    public const val BRIGHTNESS: Int = 0x01
    public const val SILENT_MODE: Int = 0x03
    public const val WHITELIST: Int = 0x04
    public const val DASHBOARD_SYNC: Int = 0x06
    public const val COUNTDOWN_TIMER: Int = 0x07
    public const val HEADUP_MODE: Int = 0x08
    public const val TELEPROMPTER: Int = 0x09
    public const val NAVIGATION: Int = 0x0a
    public const val HEADUP_ANGLE: Int = 0x0b
    public const val MIC_CONTROL: Int = 0x0e
    public const val BMP_DATA: Int = 0x15
    public const val BMP_CRC: Int = 0x16
    public const val CLEAR_EXIT: Int = 0x18
    public const val QUICK_NOTE: Int = 0x1e
    public const val BMP_END: Int = 0x20
    public const val QUICK_NOTE_RELEASE: Int = 0x21
    public const val HEARTBEAT: Int = 0x25
    public const val SETTINGS: Int = 0x26
    public const val WEAR_DETECTION: Int = 0x27
    public const val BRIGHTNESS_QUERY: Int = 0x29
    public const val ANTI_SHAKE_QUERY: Int = 0x2a
    public const val SILENT_MODE_QUERY: Int = 0x2b
    public const val BATTERY: Int = 0x2c
    public const val WAKEUP_ANGLE_QUERY: Int = 0x32
    public const val GLASSES_SN_QUERY: Int = 0x33
    public const val DEVICE_SN_QUERY: Int = 0x34
    public const val SYSTEM_STATUS_QUERY: Int = 0x39
    public const val WEAR_DETECT_QUERY: Int = 0x3a
    public const val DISPLAY_POSITION_QUERY: Int = 0x3b
    public const val HARDWARE_SETTING_QUERY: Int = 0x3f
    public const val UNPAIR: Int = 0x47
    public const val NOTIFICATION: Int = 0x4b
    public const val INIT: Int = 0x4d
    public const val SEND_TEXT: Int = 0x4e
    public const val NOTIFICATION_AUTO_DISPLAY: Int = 0x4f
    public const val DASHBOARD_STATE: Int = 0x50
    public const val LIVE_TEXT: Int = 0x52
    public const val LIVE_TEXT_KEEPALIVE: Int = 0x53
    public const val MIC_AUDIO: Int = 0xf1
    public const val TOUCH_EVENT: Int = 0xf5
    public const val ACK_SUCCESS: Int = 0xc9
}

/** Sub-command codes for `0x26` settings packets. */
public object HardwareSettingSub {
    public const val DOUBLE_TAP: Int = 0x05
    public const val BRIGHTNESS_PERCENT: Int = 0x06
    public const val LONG_PRESS_ENABLED: Int = 0x07
    public const val HEAD_UP_MIC_DISABLED: Int = 0x08
}
