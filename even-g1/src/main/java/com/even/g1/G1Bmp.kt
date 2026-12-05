package com.even.g1

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 576x136 1-bit monochrome BMP encoding for the Even G1 waveguide displays.
 * A faithful Kotlin port of `bmp.ts` from `even-g1-web` (pure JVM, no Android deps).
 */
public object G1Bmp {
    public const val G1_BMP_WIDTH: Int = 576
    public const val G1_BMP_HEIGHT: Int = 136
    public const val G1_BMP_HEADER_BYTES: Int = 62
    public const val G1_BMP_ROW_BYTES: Int = G1_BMP_WIDTH / 8
    public const val BMP_PACKET_PAYLOAD_BYTES: Int = 194
    public val BMP_STORAGE_ADDRESS: ByteArray = byteArrayOf(0x00, 0x1c, 0x00, 0x00)
    public const val G1_BMP_TOTAL_BYTES: Int = G1_BMP_HEADER_BYTES + G1_BMP_ROW_BYTES * G1_BMP_HEIGHT
    public const val DEFAULT_BMP_PADDING: Int = 12
    public const val DEFAULT_BMP_OFFSET_Y: Int = 12

    private val CRC32_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var c = i
            repeat(8) {
                c = if (c and 1 != 0) 0xedb88320.toInt() xor (c ushr 1) else c ushr 1
            }
            table[i] = c
        }
    }

    /** Computes standard IEEE 802.3 / CRC32-XZ checksum (unsigned 32-bit, returned as Int). */
    public fun crc32(data: ByteArray): Int {
        var crc = 0xffffffffL
        for (b in data) {
            val index = ((crc xor (b.toLong() and 0xff)) and 0xff).toInt()
            crc = (CRC32_TABLE[index].toLong() and 0xffffffffL) xor (crc ushr 8)
        }
        return (crc xor 0xffffffffL).toInt()
    }

    /** Validates whether [data] is a 576x136 1-bit monochrome BMP with a 62-byte header. */
    public fun isValidG1Bmp(data: ByteArray): Boolean {
        if (data.size != G1_BMP_TOTAL_BYTES) return false
        if (data[0] != 0x42.toByte() || data[1] != 0x4d.toByte()) return false
        val view = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val pixelOffset = view.getInt(10)
        val width = view.getInt(18)
        val height = view.getInt(22)
        val bpp = view.getShort(28).toInt() and 0xffff
        return pixelOffset == G1_BMP_HEADER_BYTES &&
            width == G1_BMP_WIDTH &&
            kotlin.math.abs(height) == G1_BMP_HEIGHT &&
            bpp == 1
    }

    /**
     * Encodes a 576x136 ARGB pixel buffer ([pixels][y * width + x], Android-style
     * ARGB `0xAARRGGBB`) into an Even G1 1-bit monochrome BMP. Rows are packed
     * bottom-up with MSB-first pixel ordering and a standard 62-byte BMP header.
     *
     * The G1 palette maps lit pixels to palette index 0 and dark pixels to index 1,
     * so dark pixels have their bit set in the packed row bytes.
     */
    public fun encodeMonochromeBmp(
        pixels: IntArray,
        width: Int,
        height: Int,
        options: BmpEncodeOptions = BmpEncodeOptions(),
    ): ByteArray {
        require(width == G1_BMP_WIDTH && height == G1_BMP_HEIGHT) {
            "Expected ${G1_BMP_WIDTH}x$G1_BMP_HEIGHT pixel buffer, received ${width}x$height."
        }
        require(pixels.size >= width * height) {
            "Pixel buffer too short: expected at least ${width * height} pixels, received ${pixels.size}."
        }

        val threshold = options.threshold.coerceIn(0, 255)
        val alphaThreshold = options.alphaThreshold.coerceIn(0, 255)
        val dither = options.dither
        val invert = options.invert
        val offsetY = options.offsetY.coerceIn(-height, height)

        val luminance = FloatArray(width * height)
        for (y in 0 until height) {
            val srcY = y - offsetY
            for (x in 0 until width) {
                var lum = 0f
                if (srcY in 0 until height) {
                    val p = srcY * width + x
                    val argb = pixels[p]
                    val alpha = (argb ushr 24) and 0xff
                    val r = (argb shr 16) and 0xff
                    val g = (argb shr 8) and 0xff
                    val b = argb and 0xff
                    lum = if (alpha < alphaThreshold) {
                        0f
                    } else {
                        (0.2126f * r + 0.7152f * g + 0.0722f * b) * (alpha / 255f)
                    }
                }
                if (invert) lum = 255f - lum
                luminance[y * width + x] = lum
            }
        }

        val out = ByteArray(G1_BMP_TOTAL_BYTES)
        val header = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val pixelBytes = G1_BMP_ROW_BYTES * G1_BMP_HEIGHT

        // BITMAPFILEHEADER (14 bytes)
        out[0] = 0x42 // 'B'
        out[1] = 0x4d // 'M'
        header.putInt(2, G1_BMP_TOTAL_BYTES)
        header.putInt(10, G1_BMP_HEADER_BYTES)

        // BITMAPINFOHEADER (40 bytes)
        header.putInt(14, 40)
        header.putInt(18, G1_BMP_WIDTH)
        header.putInt(22, G1_BMP_HEIGHT) // Positive height = bottom-up row order
        header.putShort(26, 1) // Planes
        header.putShort(28, 1) // 1 bit per pixel
        header.putInt(30, 0) // BI_RGB (uncompressed)
        header.putInt(34, pixelBytes)

        // 2-color palette (8 bytes): index 0 = lit (white/waveguide on), index 1 = dark (off)
        out[54] = 0xff.toByte(); out[55] = 0xff.toByte(); out[56] = 0xff.toByte(); out[57] = 0x00
        out[58] = 0x00; out[59] = 0x00; out[60] = 0x00; out[61] = 0x00

        for (y in 0 until height) {
            val rowStart = y * width
            val bmpRowOffset = G1_BMP_HEADER_BYTES + (height - 1 - y) * G1_BMP_ROW_BYTES

            for (x in 0 until width) {
                val idx = rowStart + x
                val oldVal = luminance[idx]
                val lit = if (oldVal >= threshold) 1 else 0

                if (lit == 0) {
                    out[bmpRowOffset + (x shr 3)] = (out[bmpRowOffset + (x shr 3)].toInt() or (1 shl (7 - (x and 7)))).toByte()
                }

                if (dither) {
                    val err = oldVal - if (lit == 1) 255f else 0f
                    if (x + 1 < width) {
                        luminance[idx + 1] += err * (7f / 16f)
                    }
                    if (y + 1 < height) {
                        val nextRow = idx + width
                        if (x > 0) luminance[nextRow - 1] += err * (3f / 16f)
                        luminance[nextRow] += err * (5f / 16f)
                        if (x + 1 < width) luminance[nextRow + 1] += err * (1f / 16f)
                    }
                }
            }
        }

        return out
    }

    /**
     * Builds `0x15` BMP data packets (194-byte chunks with storage address on index 0),
     * `0x20` end marker, and `0x16` big-endian CRC32-XZ verification packet.
     */
    public fun buildBmpPackets(bmpData: ByteArray): BmpPackets {
        require(bmpData.isNotEmpty()) { "BMP image payload must not be empty." }

        val dataPackets = mutableListOf<ByteArray>()
        var idx = 0
        var offset = 0
        while (offset < bmpData.size) {
            val end = minOf(offset + BMP_PACKET_PAYLOAD_BYTES, bmpData.size)
            val slice = bmpData.copyOfRange(offset, end)
            if (idx == 0) {
                val packet = ByteArray(2 + BMP_STORAGE_ADDRESS.size + slice.size)
                packet[0] = Opcodes.BMP_DATA.toByte()
                packet[1] = 0x00
                BMP_STORAGE_ADDRESS.copyInto(packet, 2)
                slice.copyInto(packet, 2 + BMP_STORAGE_ADDRESS.size)
                dataPackets.add(packet)
            } else {
                val packet = ByteArray(2 + slice.size)
                packet[0] = Opcodes.BMP_DATA.toByte()
                packet[1] = idx.toByte()
                slice.copyInto(packet, 2)
                dataPackets.add(packet)
            }
            offset += BMP_PACKET_PAYLOAD_BYTES
            idx += 1
        }

        require(dataPackets.size <= 255) { "BMP payload exceeds maximum 255-packet BLE sequence limit." }

        val endPacket = byteArrayOf(Opcodes.BMP_END.toByte(), 0x0d, 0x0e)

        // Firmware calculates CRC32-XZ over the 4-byte storage address followed by raw BMP bytes.
        val crcInput = ByteArray(BMP_STORAGE_ADDRESS.size + bmpData.size)
        BMP_STORAGE_ADDRESS.copyInto(crcInput, 0)
        bmpData.copyInto(crcInput, BMP_STORAGE_ADDRESS.size)
        val crc = crc32(crcInput)

        val crcPacket = byteArrayOf(
            Opcodes.BMP_CRC.toByte(),
            ((crc ushr 24) and 0xff).toByte(),
            ((crc ushr 16) and 0xff).toByte(),
            ((crc ushr 8) and 0xff).toByte(),
            (crc and 0xff).toByte(),
        )

        return BmpPackets(dataPackets, endPacket, crcPacket)
    }

    public data class BmpPackets(
        val dataPackets: List<ByteArray>,
        val endPacket: ByteArray,
        val crcPacket: ByteArray,
    )
}
