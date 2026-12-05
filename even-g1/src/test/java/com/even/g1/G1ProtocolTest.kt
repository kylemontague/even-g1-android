package com.even.g1

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G1ProtocolTest {

    @Test
    fun `buildInitPacket is 0x4D 0x01`() {
        assertTrue(byteArrayOf(0x4d.toByte(), 0x01).contentEquals(G1Protocol.buildInitPacket()))
    }

    @Test
    fun `buildHeartbeatPacket embeds seq twice`() {
        val packet = G1Protocol.buildHeartbeatPacket(0x2a)
        assertEquals(6, packet.size)
        assertEquals(0x25, packet[0].toInt() and 0xff)
        assertEquals(0x06, packet[1].toInt() and 0xff)
        assertEquals(0x00, packet[2].toInt() and 0xff)
        assertEquals(0x2a, packet[3].toInt() and 0xff)
        assertEquals(0x04, packet[4].toInt() and 0xff)
        assertEquals(0x2a, packet[5].toInt() and 0xff)
    }

    @Test
    fun `buildClearPacket is single 0x18 byte`() {
        assertEquals(1, G1Protocol.buildClearPacket().size)
        assertEquals(0x18, G1Protocol.buildClearPacket()[0].toInt() and 0xff)
    }

    @Test
    fun `buildBrightnessPacket clamps to 0-42`() {
        assertEquals(42, G1Protocol.buildBrightnessPacket(100)[1].toInt() and 0xff)
        assertEquals(0, G1Protocol.buildBrightnessPacket(-5)[1].toInt() and 0xff)
        assertEquals(1, G1Protocol.buildBrightnessPacket(20, auto = true)[2].toInt() and 0xff)
    }

    @Test
    fun `buildTextPackets frames 0x4E headers with paging and mode`() {
        val text = "x".repeat(200) // forces 2 chunks at 180 bytes
        val packets = G1Protocol.buildTextPackets(text, seq = 7, TextDisplayMode.INTERACTIVE, 2, 3)
        assertEquals(2, packets.size)
        for ((idx, packet) in packets.withIndex()) {
            assertEquals(0x4e, packet[0].toInt() and 0xff)
            assertEquals(7, packet[1].toInt() and 0xff)
            assertEquals(2, packet[2].toInt() and 0xff)
            assertEquals(idx, packet[3].toInt() and 0xff)
            assertEquals(0x51, packet[4].toInt() and 0xff)
            assertEquals(2, packet[7].toInt() and 0xff)
            assertEquals(3, packet[8].toInt() and 0xff)
        }
        assertEquals(9 + 180, packets[0].size)
        assertEquals(9 + 20, packets[1].size)
        assertEquals("x".repeat(200), packets.foldIndexed(ByteArray(0)) { i, acc, p ->
            val payload = p.copyOfRange(9, p.size)
            if (i == 0) payload else acc + payload
        }.decodeToString())
    }

    @Test
    fun `buildTextPackets preserves multibyte characters across chunks`() {
        val text = "漢字漢字漢字" // 3-byte characters, 18 bytes total
        val packets = G1Protocol.buildTextPackets(text, 0, TextDisplayMode.STATIC, 1, 1)
        val payload = packets.fold(ByteArray(0)) { acc, p -> acc + p.copyOfRange(9, p.size) }
        assertEquals(text, payload.decodeToString())
    }

    @Test
    fun `buildBmpPackets chunks at 194 bytes with address on first packet`() {
        val bmp = G1Bmp.encodeMonochromeBmp(IntArray(576 * 136), 576, 136)
        val result = G1Bmp.buildBmpPackets(bmp)

        val expectedChunks = (9854 + 194 - 1) / 194
        assertEquals(expectedChunks, result.dataPackets.size)

        val first = result.dataPackets[0]
        assertEquals(0x15, first[0].toInt() and 0xff)
        assertEquals(0, first[1].toInt() and 0xff)
        assertEquals(0x00, first[2].toInt() and 0xff)
        assertEquals(0x1c, first[3].toInt() and 0xff)
        assertEquals(194 + 6, first.size)

        assertEquals(0x15, result.dataPackets[1][0].toInt() and 0xff)
        assertEquals(1, result.dataPackets[1][1].toInt() and 0xff)

        assertEquals(0x20, result.endPacket[0].toInt() and 0xff)
        assertEquals(0x16, result.crcPacket[0].toInt() and 0xff)

        val crcInput = byteArrayOf(0x00, 0x1c, 0x00, 0x00) + bmp
        val expected = G1Bmp.crc32(crcInput)
        val packetCrc = ((result.crcPacket[1].toInt() and 0xff) shl 24) or
            ((result.crcPacket[2].toInt() and 0xff) shl 16) or
            ((result.crcPacket[3].toInt() and 0xff) shl 8) or
            (result.crcPacket[4].toInt() and 0xff)
        assertEquals(expected, packetCrc)
    }

    @Test
    fun `buildNotificationPackets chunks JSON at 176 bytes with 4-byte header`() {
        val notification = G1Notification(
            title = "Standup",
            message = "Room 4B in 5m",
            appIdentifier = "com.example",
            displayName = "Test",
            timestampMs = 1700000000000L,
        )
        val packets = G1Protocol.buildNotificationPackets(notification, notifyId = 3)
        assertTrue(packets.size >= 1)
        val joined = packets.fold(ByteArray(0)) { acc, p -> acc + p.copyOfRange(4, p.size) }
        val json = joined.decodeToString()
        assertTrue(json.startsWith("{\"ncs_notification\":"))
        assertTrue(json.contains("\"title\":\"Standup\""))
        assertTrue(json.contains("\"message\":\"Room 4B in 5m\""))
        assertTrue(json.contains("\"type\":\"Add\"}"))
        for ((idx, packet) in packets.withIndex()) {
            assertEquals(0x4b, packet[0].toInt() and 0xff)
            assertEquals(3, packet[1].toInt() and 0xff)
            assertEquals(packets.size, packet[2].toInt() and 0xff)
            assertEquals(idx, packet[3].toInt() and 0xff)
        }
    }

    @Test
    fun `buildWhitelistPackets embeds app list`() {
        val packets = G1Protocol.buildWhitelistPackets(listOf(AppWhitelistEntry("com.a", "App A")))
        val json = packets.fold(ByteArray(0)) { acc, p -> acc + p.copyOfRange(3, p.size) }.decodeToString()
        assertTrue(json.contains("\"app\":{\"list\":[{\"id\":\"com.a\",\"name\":\"App A\"}],\"enable\":true}"))
    }

    @Test
    fun `buildDashboardTimeSyncPacket is 22 bytes little endian`() {
        val packet = G1Protocol.buildDashboardTimeSyncPacket(DashboardSyncOptions(dateMs = 0L, temperature = 5), seq = 9)
        assertEquals(22, packet.size)
        assertEquals(0x06, packet[0].toInt() and 0xff)
        assertEquals(0x16, packet[1].toInt() and 0xff)
        assertEquals(9, packet[3].toInt() and 0xff)
        assertEquals(0x01, packet[4].toInt() and 0xff)
    }

    @Test
    fun `buildDisplayPositionPacket clamps height and depth`() {
        val packet = G1Protocol.buildDisplayPositionPacket(99, 0, preview = true, seq = 2)
        assertEquals(0x26, packet[0].toInt() and 0xff)
        assertEquals(0x08, packet[1].toInt() and 0xff)
        assertEquals(1, packet[5].toInt() and 0xff)
        assertEquals(8, packet[6].toInt() and 0xff)
        assertEquals(1, packet[7].toInt() and 0xff)
    }

    @Test
    fun `buildQuickNoteAddPacket writes title and text with lengths`() {
        val packet = G1Protocol.buildQuickNoteAddPacket(1, "Gate", "Terminal 2 B14", versionByte = 0xab)
        assertEquals(0x1e, packet[0].toInt() and 0xff)
        assertEquals(0xab.toByte(), packet[3])
        assertEquals(1, packet[9].toInt() and 0xff) // slot
        assertEquals(4, packet[11].toInt() and 0xff) // title length
        assertEquals("Gate", packet.copyOfRange(12, 12 + 4).decodeToString())
        val textLenIdx = 12 + 4
        assertEquals(14, packet[textLenIdx].toInt() and 0xff)
        assertEquals("Terminal 2 B14", packet.copyOfRange(textLenIdx + 2, packet.size).decodeToString())
    }

    @Test
    fun `buildQuickNoteDeletePacket is 16 bytes for slot`() {
        val packet = G1Protocol.buildQuickNoteDeletePacket(2)
        assertEquals(16, packet.size)
        assertEquals(2, packet[9].toInt() and 0xff)
    }

    @Test
    fun `buildLiveTextPackets emits marker packet and text window packet`() {
        val result = G1Protocol.buildLiveTextPackets("one two three four five", seq = 0)
        assertEquals(2, result.packets.size)
        val line1 = result.packets[0]
        assertEquals(0x52, line1[0].toInt() and 0xff)
        assertEquals(14, line1.size)
        assertEquals(0x0a, line1[12].toInt() and 0xff)

        val line2 = result.packets[1]
        assertEquals(0x52, line2[0].toInt() and 0xff)
        assertEquals(13 + result.visibleText.encodeToByteArray().size, line2.size)
        assertEquals(0x0a, line2[line2.size - 1].toInt() and 0xff)
        assertTrue(line2.copyOfRange(12, line2.size - 1).decodeToString().endsWith("five"))
        assertEquals(2, result.nextSeq)
    }

    @Test
    fun `buildNavTripStatusPacket frames length and direction`() {
        val packet = G1Protocol.buildNavTripStatusPacket(
            0x11,
            NavigationInfo(direction = NavigationDirection.RIGHT, turnDistance = "120m", roadName = "Market Street"),
        )
        assertEquals(0x0a, packet[0].toInt() and 0xff)
        val total = (packet[1].toInt() and 0xff) or ((packet[2].toInt() and 0xff) shl 8)
        assertEquals(packet.size, total)
        assertEquals(0x11, packet[3].toInt() and 0xff)
        assertEquals(0x01, packet[4].toInt() and 0xff) // TRIP_STATUS sub
        assertEquals(0x03, packet[5].toInt() and 0xff) // direction right
    }

    @Test
    fun `buildNavBlankMiniMap is RLE zero runs totalling 4624 bytes`() {
        val map = G1Protocol.buildNavBlankMiniMap()
        assertEquals(38, map.size) // 18 full runs of 255 + a final run of 34
        for (i in 0 until 18) {
            assertEquals(255.toByte(), map[2 * i])
            assertEquals(0.toByte(), map[2 * i + 1])
        }
        assertEquals(34.toByte(), map[36])
        assertEquals(0.toByte(), map[37])
    }

    @Test
    fun `buildTeleprompterInitPackets chunk and timestamp`() {
        val packets = G1Protocol.buildTeleprompterInitPackets(
            text = "x".repeat(400),
            mode = TeleprompterWorkMode.AI,
            countdownSeconds = 3,
            progressPercent = 10,
            timestampMs = 0x0102030405060708L,
            seq = 5,
        )
        assertEquals(3, packets.size) // 400 bytes / 170 = 3 chunks
        for ((i, packet) in packets.withIndex()) {
            assertEquals(0x09, packet[0].toInt() and 0xff)
            val totalLen = (packet[1].toInt() and 0xff) or ((packet[2].toInt() and 0xff) shl 8)
            assertEquals(packet.size, totalLen)
            assertEquals(5, packet[3].toInt() and 0xff)
            assertEquals(0x01, packet[4].toInt() and 0xff)
            val totalChunks = (packet[5].toInt() and 0xff) or ((packet[6].toInt() and 0xff) shl 8)
            val chunkIdx = (packet[7].toInt() and 0xff) or ((packet[8].toInt() and 0xff) shl 8)
            assertEquals(3, totalChunks)
            assertEquals(i + 1, chunkIdx)
            assertEquals(3, packet[9].toInt() and 0xff)
            assertEquals(0x02, packet[10].toInt() and 0xff) // ai mode
            assertEquals(10, packet[11].toInt() and 0xff)
        }
        val last = packets.last()
        var ts = 0L
        for (i in 0 until 8) {
            ts = ts or ((last[last.size - 8 + i].toLong() and 0xff) shl (8 * i))
        }
        assertEquals(0x0102030405060708L, ts)
    }

    @Test
    fun `createCountdownHeader renders minutes then m ss`() {
        val header = G1Protocol.createCountdownHeader(totalMs = 10 * 60_000 + 30_000)
        assertEquals("10min", header.render())
        assertEquals(60_000L, header.tickMs())

        val close = G1Protocol.createCountdownHeader(totalMs = 149_000, secondsStepSeconds = 5)
        // 149_000ms minus sub-millisecond render latency lands in the 2:25 step bucket.
        assertEquals("2:25", close.render())
        assertEquals(5_000L, close.tickMs())
    }
}
