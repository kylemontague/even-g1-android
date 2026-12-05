package com.even.g1

/**
 * A header-line renderer for scrolling text. Override [tickMs] to declare a
 * dynamic refresh cadence (see [G1Protocol.createCountdownHeader]).
 */
public fun interface HeaderLine {
    public fun render(): String

    /** Refresh cadence in ms, or [Long.MAX_VALUE] for a static header. */
    public fun tickMs(): Long = Long.MAX_VALUE
}

/** Pure text helpers shared by the display strategies. */
public object G1Text {

    /** Cuts UTF-8 string bytes to at most [maxBytes] without splitting a multi-byte codepoint. */
    public fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val bytes = text.encodeToByteArray()
        if (bytes.size <= maxBytes) return bytes
        var end = maxBytes.coerceAtLeast(0)
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
            end -= 1
        }
        return bytes.copyOf(end)
    }

    /** Splits UTF-8 byte payloads into chunks on valid codepoint boundaries. */
    public fun chunkUtf8Bytes(bytes: ByteArray, maxChunkBytes: Int): List<ByteArray> {
        if (bytes.isEmpty()) return listOf(ByteArray(0))
        val chunks = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < bytes.size) {
            var end = minOf(offset + maxChunkBytes, bytes.size)
            if (end < bytes.size) {
                while (end > offset && (bytes[end].toInt() and 0xC0) == 0x80) {
                    end -= 1
                }
                if (end == offset) {
                    end = minOf(offset + maxChunkBytes, bytes.size)
                }
            }
            chunks.add(bytes.copyOfRange(offset, end))
            offset = end
        }
        return chunks
    }

    /** Checks whether a BLE advertised name matches Even G1 formats (e.g. "Even G1_5_L_47AF55" or "G1_45_L_92333"). */
    public fun isEvenG1DeviceName(name: String?): Boolean {
        if (name == null) return false
        return Regex("^(?:Even\\s+)?G1_", RegexOption.IGNORE_CASE).containsMatchIn(name) ||
            Regex("^Even G1\\b", RegexOption.IGNORE_CASE).containsMatchIn(name)
    }

    /** Extracts the 2nd underscore-delimited channel segment from 4-part G1 names. */
    public fun parseChannelFromName(name: String?): String? {
        if (name == null || !isEvenG1DeviceName(name)) return null
        val parts = name.split("_")
        if (parts.size != 4) return null
        return parts[1].ifEmpty { null }
    }

    /** Infers arm side from standard Even G1 advertisement names (e.g. "Even G1_42_L_1A2B"). */
    public fun detectSideFromName(name: String?): ArmSide? {
        if (name == null) return null
        val l = Regex("[_ -]L(?:[_ -]|$)", RegexOption.IGNORE_CASE).containsMatchIn(name) ||
            Regex("\\bleft\\b", RegexOption.IGNORE_CASE).containsMatchIn(name)
        if (l) return ArmSide.LEFT
        val r = Regex("[_ -]R(?:[_ -]|$)", RegexOption.IGNORE_CASE).containsMatchIn(name) ||
            Regex("\\bright\\b", RegexOption.IGNORE_CASE).containsMatchIn(name)
        if (r) return ArmSide.RIGHT
        return null
    }

    /** Word-wraps text to approximate G1 display width (~40 chars at default 21pt font). */
    public fun wrapLines(text: String, charsPerLine: Int = 40): List<String> {
        val maxChars = if (charsPerLine >= 1) charsPerLine else 40
        val lines = mutableListOf<String>()
        for (paragraph in text.split("\n")) {
            if (paragraph.isBlank()) {
                lines.add("")
                continue
            }
            var current = ""
            for (rawWord in paragraph.split(Regex("\\s+"))) {
                if (rawWord.isEmpty()) continue
                for (i in rawWord.indices step maxChars) {
                    val word = rawWord.substring(i, minOf(i + maxChars, rawWord.length))
                    current = when {
                        current.isEmpty() -> word
                        current.length + 1 + word.length <= maxChars -> "$current $word"
                        else -> {
                            lines.add(current)
                            word
                        }
                    }
                }
            }
            if (current.isNotEmpty()) lines.add(current)
        }
        return lines
    }

    /** Splits wrapped lines into fixed-height screen pages (default 5 lines/screen). */
    public fun paginateLines(lines: List<String>, linesPerPage: Int = 5): List<String> {
        val safe = if (linesPerPage >= 1) linesPerPage else 5
        val pages = mutableListOf<String>()
        for (i in lines.indices step safe) {
            pages.add(lines.subList(i, minOf(i + safe, lines.size)).joinToString("\n"))
        }
        return if (pages.isEmpty()) listOf("") else pages
    }

    private fun normalizeWords(text: String): List<String> =
        text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]+"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

    /**
     * Matches live speech recognition text against wrapped teleprompter lines,
     * scanning strictly forward from [currentIndex]. Returns the line index to jump to.
     */
    public fun matchTeleprompterProgress(
        spokenText: String,
        lines: List<String>,
        currentIndex: Int,
        lookaheadLines: Int = 8,
        minMatchWords: Int = 2,
    ): Int {
        if (lines.isEmpty() || spokenText.isBlank()) return currentIndex.coerceAtLeast(0)
        val spokenWords = normalizeWords(spokenText)
        if (spokenWords.isEmpty()) return currentIndex.coerceAtLeast(0)

        val start = currentIndex.coerceIn(0, lines.size - 1)
        val end = minOf(lines.size - 1, start + lookaheadLines.coerceAtLeast(0))
        val tailWords = spokenWords.takeLast(8)

        var bestIdx = start
        var bestScore = 0.0

        for (idx in start..end) {
            val lineWords = normalizeWords(lines[idx])
            if (lineWords.isEmpty()) continue

            var lineCursor = 0
            var orderedHits = 0
            var consecutive = 0
            var maxConsecutive = 0
            var lastMatchLinePos = -2

            for (word in tailWords) {
                var foundAt = -1
                for (li in lineCursor until lineWords.size) {
                    if (lineWords[li] == word) {
                        foundAt = li
                        break
                    }
                }
                if (foundAt != -1) {
                    orderedHits += 1
                    consecutive = if (foundAt == lastMatchLinePos + 1) consecutive + 1 else 1
                    if (consecutive > maxConsecutive) maxConsecutive = consecutive
                    lastMatchLinePos = foundAt
                    lineCursor = foundAt + 1
                }
            }

            val singleDistinctiveHit = lineWords.size <= 2 &&
                orderedHits == 1 &&
                tailWords.any { it.length >= 5 && lineWords.contains(it) }

            if (orderedHits < minMatchWords && !singleDistinctiveHit) continue

            val distancePenalty = (idx - start) * 0.25
            val score = orderedHits * 2 + maxConsecutive - distancePenalty
            if (score > bestScore) {
                bestScore = score
                bestIdx = idx
            }
        }

        return bestIdx
    }
}
