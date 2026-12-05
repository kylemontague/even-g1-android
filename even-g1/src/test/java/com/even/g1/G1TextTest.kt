package com.even.g1

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class G1TextTest {

    @Test
    fun `wrapLines splits long words and fills lines up to max chars`() {
        val lines = G1Text.wrapLines("hello world this is a somewhat longer sentence", 10)
        assertTrue(lines.all { it.length <= 10 })
        assertEquals(listOf("hello", "world this", "is a", "somewhat", "longer", "sentence"), lines)
    }

    @Test
    fun `wrapLines keeps blank paragraphs as blank lines`() {
        val lines = G1Text.wrapLines("a\n\nb", 40)
        assertEquals(listOf("a", "", "b"), lines)
    }

    @Test
    fun `wrapLines breaks oversized unbroken tokens`() {
        val lines = G1Text.wrapLines("aaaaaaaaaaaa", 5)
        assertEquals(listOf("aaaaa", "aaaaa", "aa"), lines)
    }

    @Test
    fun `paginateLines groups into pages of n lines`() {
        val pages = G1Text.paginateLines(listOf("1", "2", "3", "4", "5", "6"), 5)
        assertEquals(listOf("1\n2\n3\n4\n5", "6"), pages)
    }

    @Test
    fun `paginateLines returns single empty page for no lines`() {
        assertEquals(listOf(""), G1Text.paginateLines(emptyList(), 5))
    }

    @Test
    fun `chunkUtf8Bytes never splits multibyte characters`() {
        val text = "aéü漢字" // mixed 1, 2 and 3-byte UTF-8 characters
        val bytes = text.encodeToByteArray()
        val chunks = G1Text.chunkUtf8Bytes(bytes, 3)
        val joined = chunks.reduce { acc, chunk -> acc + chunk }
        assertTrue(joined.contentEquals(bytes))
        assertEquals(text, joined.decodeToString())
    }

    @Test
    fun `truncateUtf8 cuts on codepoint boundary`() {
        val text = "ééé"
        val truncated = G1Text.truncateUtf8(text, 4)
        assertEquals("éé", truncated.decodeToString())
    }

    @Test
    fun `detectSideFromName parses standard G1 names`() {
        assertEquals(ArmSide.LEFT, G1Text.detectSideFromName("Even G1_42_L_1A2B"))
        assertEquals(ArmSide.RIGHT, G1Text.detectSideFromName("G1_45_R_92333"))
        assertEquals(ArmSide.LEFT, G1Text.detectSideFromName("Even G1-L-42"))
        assertNull(G1Text.detectSideFromName("Even G1_42_X_1A2B"))
        assertNull(G1Text.detectSideFromName(null))
    }

    @Test
    fun `isEvenG1DeviceName matches G1 formats`() {
        assertTrue(G1Text.isEvenG1DeviceName("Even G1_5_L_47AF55"))
        assertTrue(G1Text.isEvenG1DeviceName("G1_45_L_92333"))
        assertFalse(G1Text.isEvenG1DeviceName("Even G2_1_L_1"))
        assertFalse(G1Text.isEvenG1DeviceName(null))
    }

    @Test
    fun `parseChannelFromName extracts channel segment`() {
        assertEquals("45", G1Text.parseChannelFromName("G1_45_L_92333"))
        assertNull(G1Text.parseChannelFromName("Other_45_L_1"))
    }

    @Test
    fun `matchTeleprompterProgress advances forward on spoken words`() {
        val lines = G1Text.wrapLines(
            "the quick brown fox jumps over the lazy dog and keeps running far away into the woods",
            20,
        )
        val idx = G1Text.matchTeleprompterProgress("jumps over the lazy", lines, 0)
        assertTrue(idx > 0)
    }

    @Test
    fun `matchTeleprompterProgress never jumps backwards`() {
        val lines = listOf("alpha beta", "gamma delta")
        assertEquals(1, G1Text.matchTeleprompterProgress("alpha beta", lines, 1))
    }
}
