package com.even.g1

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G1BmpTest {

    @Test
    fun `crc32 matches known IEEE vectors`() {
        // 0xCBF43926 exceeds Int.MAX_VALUE, so the hex literal is typed Long;
        // convert explicitly or JUnit boxes Long vs Int and never compares equal.
        assertEquals(0xCBF43926.toInt(), G1Bmp.crc32("123456789".encodeToByteArray()))
        assertEquals(0x00000000, G1Bmp.crc32(ByteArray(0)))
    }

    @Test
    fun `encodeMonochromeBmp produces valid 9854 byte bottom-up bmp`() {
        val pixels = IntArray(576 * 136) { 0xFF000000.toInt() } // opaque black
        val bmp = G1Bmp.encodeMonochromeBmp(pixels, 576, 136)
        assertEquals(G1Bmp.G1_BMP_TOTAL_BYTES, bmp.size)
        assertTrue(G1Bmp.isValidG1Bmp(bmp))

        assertEquals('B'.code.toByte(), bmp[0])
        assertEquals('M'.code.toByte(), bmp[1])
        assertEquals(G1Bmp.G1_BMP_TOTAL_BYTES, readLe32(bmp, 2))
        assertEquals(G1Bmp.G1_BMP_HEADER_BYTES, readLe32(bmp, 10))
        assertEquals(40, readLe32(bmp, 14))
        assertEquals(576, readLe32(bmp, 18))
        assertEquals(136, readLe32(bmp, 22))
        assertEquals(1, readLe16(bmp, 26))
        assertEquals(1, readLe16(bmp, 28))
    }

    @Test
    fun `white pixel maps to palette 0 lit bit and black to set bit`() {
        val pixels = IntArray(576 * 136) { 0xFFFFFFFF.toInt() } // all white
        pixels[0] = 0xFF000000.toInt() // top-left black
        val bmp = G1Bmp.encodeMonochromeBmp(pixels, 576, 136)

        val headerBytes = G1Bmp.G1_BMP_HEADER_BYTES
        val rowBytes = G1Bmp.G1_BMP_ROW_BYTES

        // Bottom-up rows: image row 0 is stored in the last row block.
        val row0 = headerBytes + (136 - 1) * rowBytes
        assertEquals(0x80, bmp[row0].toInt() and 0x80) // dark pixel -> bit set (palette 1, off)
        assertEquals(0, bmp[row0].toInt() and 0x7f) // neighbouring lit pixels -> bits clear (palette 0, lit)

        // A bottom row (image row 135) is stored first.
        val row135 = headerBytes
        assertEquals(0, bmp[row135].toInt()) // all white row -> all bits clear
    }

    @Test
    fun `offsetY shifts luminance source without changing buffer size`() {
        val pixels = IntArray(576 * 136) { 0xFFFFFFFF.toInt() }
        val shifted = G1Bmp.encodeMonochromeBmp(
            pixels,
            576,
            136,
            BmpEncodeOptions(offsetY = 12, dither = false),
        )
        assertEquals(G1Bmp.G1_BMP_TOTAL_BYTES, shifted.size)
    }

    @Test
    fun `isValidG1Bmp rejects wrong sizes`() {
        assertFalse(G1Bmp.isValidG1Bmp(ByteArray(100)))
        val bmp = G1Bmp.encodeMonochromeBmp(IntArray(576 * 136), 576, 136)
        assertFalse(G1Bmp.isValidG1Bmp(bmp.copyOfRange(0, bmp.size - 1)))
    }

    @Test
    fun `buildBmpPackets rejects empty payload`() {
        try {
            G1Bmp.buildBmpPackets(ByteArray(0))
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
        }
    }

    private fun readLe16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)

    private fun readLe32(data: ByteArray, offset: Int): Int {
        var value = 0
        for (i in 0 until 4) {
            value = value or ((data[offset + i].toInt() and 0xff) shl (8 * i))
        }
        return value
    }
}
