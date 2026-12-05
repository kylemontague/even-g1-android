package com.even.g1

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboundDecoderTest {

    @Test
    fun `touch events decode to taps and head tilt`() {
        assertEquals(1, (InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0xf5.toByte(), 0x01)) as G1Event.Tap).count)
        assertEquals(2, (InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0xf5.toByte(), 0x00)) as G1Event.Tap).count)
        assertEquals(3, (InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0xf5.toByte(), 0x04)) as G1Event.Tap).count)

        val up = InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0xf5.toByte(), 0x02)) as G1Event.HeadTilt
        assertEquals(G1Event.HeadTilt.Direction.UP, up.direction)

        val wearOn = InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0xf5.toByte(), 0x06)) as G1Event.WearState
        assertTrue(wearOn.worn)

        val press = InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0xf5.toByte(), 0x17)) as G1Event.LongPressStart
        assertEquals(ArmSide.LEFT, press.side)
        val release = InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0xf5.toByte(), 0x18)) as G1Event.LongPressEnd
        assertEquals(ArmSide.LEFT, release.side)
    }

    @Test
    fun `battery frame with firmware decodes device info`() {
        val frame = byteArrayOf(
            0x2c.toByte(), 0x66.toByte(), 75,
            0x00, 0x00, 0x00, 0x00,
            1, 6, 6, // master 1.6.6
            1, 6, 6, // slave 1.6.6
            1, 2, // ble 1.2
        )
        val event = InboundDecoder.decode(ArmSide.RIGHT, frame) as G1Event.Battery
        assertEquals(75, event.percent)
        assertEquals("1.6.6", event.deviceInfo?.masterFirmware)
        assertEquals("1.2", event.deviceInfo?.bleFirmware)
    }

    @Test
    fun `battery percent over 100 is rejected`() {
        assertNull(InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0x2c.toByte(), 0x66.toByte(), 120)))
    }

    @Test
    fun `ack success and failure decode`() {
        val ok = InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0x18.toByte(), 0xc9.toByte())) as G1Event.Ack
        assertTrue(ok.ok)
        val fail = InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0x16.toByte(), 0x00, 0x00, 0x00, 0x00, 0xca.toByte())) as G1Event.Ack
        assertEquals(false, fail.ok)
        assertEquals(0x16, fail.opcode)
    }

    @Test
    fun `mic audio strips opcode header`() {
        val payload = ByteArray(200) { (it % 253).toByte() }
        val event = InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0xf1.toByte(), 0x2a) + payload) as G1Event.AudioData
        assertEquals(0x2a, event.seq)
        assertEquals(200, event.data.size)
    }

    @Test
    fun `brightness query response decodes with auto flag`() {
        val event = InboundDecoder.decode(ArmSide.LEFT, byteArrayOf(0x29.toByte(), 0x65.toByte(), 24, 1)) as G1Event.Brightness
        assertEquals(24, event.level)
        assertEquals(true, event.auto)
    }

    @Test
    fun `serial number decodes ascii until nul`() {
        val event = InboundDecoder.decode(
            ArmSide.RIGHT,
            byteArrayOf(0x33.toByte(), 0x65.toByte()) + "G1A1B2".encodeToByteArray() + byteArrayOf(0x00, 0x7f),
        ) as G1Event.SerialNumber
        assertEquals("G1A1B2", event.serial)
        assertEquals(G1Event.SerialNumber.Kind.GLASSES, event.kind)
    }

    @Test
    fun `display position decodes with and without ack prefix`() {
        val prefixed = InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0x3b.toByte(), 0xc9.toByte(), 3, 5)) as G1Event.DisplayPosition
        assertEquals(3, prefixed.height)
        assertEquals(5, prefixed.depth)

        val raw = InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0x3b.toByte(), 3, 5)) as G1Event.DisplayPosition
        assertEquals(3, raw.height)
        assertEquals(5, raw.depth)
    }

    @Test
    fun `quick note single variant decodes uid`() {
        val frame = ByteArray(15)
        frame[0] = 0x21
        frame[1] = 0x0f
        frame[3] = 0x07
        for (i in 7 until 15) frame[i] = i.toByte()
        val event = InboundDecoder.decode(ArmSide.LEFT, frame) as G1Event.QuickNotePress
        assertEquals(G1Event.QuickNotePress.Variant.SINGLE, event.variant)
        assertEquals(1, event.records.size)
        assertEquals("0708090a0b0c0d0e", event.records[0].uidHex)
    }

    @Test
    fun `unknown frames return null`() {
        assertNull(InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0x00, 0x01)))
        assertNull(InboundDecoder.decode(ArmSide.RIGHT, byteArrayOf(0xf5.toByte(), 0x99.toByte())))
    }
}
