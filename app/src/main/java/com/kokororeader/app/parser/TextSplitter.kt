package com.kokororeader.app.parser

object TextSplitter {
    private const val MAX_CHUNK_CHARS = 220

    private val ABBREVIATIONS = setOf(
        "mr.", "mrs.", "ms.", "dr.", "prof.", "sr.", "jr.", "st.", "vs.", "etc.",
        "fig.", "no.", "vol.", "ch.", "p.", "pp.", "e.g.", "i.e.", "u.s.", "u.k.", "a.m.", "p.m."
    )

    fun normalizeWhitespace(raw: String): String {
        return raw
            .replace("\uFEFF", "")
            .replace("\u00A0", " ")
            .replace("\t", " ")
            .replace(Regex("[ ]{2,}"), " ")
            .trim()
    }

    /**
     * Splits a single paragraph into speakable sentences / clauses suitable for Kokoro-82M.
     */
    fun splitIntoSentences(paragraph: String): List<String> {
        val cleaned = normalizeWhitespace(paragraph)
        if (cleaned.isEmpty()) return emptyList()

        val rawSentences = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        val len = cleaned.length

        while (i < len) {
            val ch = cleaned[i]
            current.append(ch)

            val isSentenceEnd = ch == '.' || ch == '!' || ch == '?'
            if (isSentenceEnd) {
                // Consume ellipses or repeated punctuation (e.g. "..." or "?!")
                while (i + 1 < len && (cleaned[i + 1] == '.' || cleaned[i + 1] == '!' || cleaned[i + 1] == '?')) {
                    i++
                    current.append(cleaned[i])
                }
                // Consume closing quotes/brackets immediately following punctuation
                while (i + 1 < len && cleaned[i + 1] in charArrayOf('"', '\'', '\u201D', '\u2019', ')', ']')) {
                    i++
                    current.append(cleaned[i])
                }

                val nextIsBoundary = (i + 1 >= len) || cleaned[i + 1].isWhitespace()
                if (nextIsBoundary && !endsWithAbbreviation(current.toString())) {
                    val s = current.toString().trim()
                    if (s.isNotEmpty()) rawSentences.add(s)
                    current.clear()
                    while (i + 1 < len && cleaned[i + 1].isWhitespace()) {
                        i++
                    }
                }
            }
            i++
        }

        val remainder = current.toString().trim()
        if (remainder.isNotEmpty()) {
            rawSentences.add(remainder)
        }

        // Break very long sentences into natural clause chunks so Kokoro stays fast and under token limits
        val finalChunks = mutableListOf<String>()
        for (sentence in rawSentences) {
            if (sentence.length <= MAX_CHUNK_CHARS) {
                finalChunks.add(sentence)
            } else {
                finalChunks.addAll(splitLongSentence(sentence))
            }
        }

        return finalChunks.filter { it.any { c -> c.isLetterOrDigit() } }
    }

    private fun endsWithAbbreviation(text: String): Boolean {
        val trimmed = text.trimEnd('"', '\'', '\u201D', '\u2019', ')', ']')
        val lastToken = trimmed.substringAfterLast(' ').lowercase()
        if (lastToken in ABBREVIATIONS) return true
        // Single uppercase initial like "J." or "A."
        if (lastToken.length == 2 && lastToken[0].isLetter() && lastToken[1] == '.') return true
        return false
    }

    private fun splitLongSentence(sentence: String): List<String> {
        val chunks = mutableListOf<String>()
        var remaining = sentence.trim()

        while (remaining.length > MAX_CHUNK_CHARS) {
            val window = remaining.substring(0, MAX_CHUNK_CHARS)
            // Prefer splitting at semicolon, colon, em-dash, or comma after midpoint
            var splitIdx = -1
            for (delim in listOf("; ", ": ", " — ", "—", ", ")) {
                val idx = window.lastIndexOf(delim)
                if (idx >= MAX_CHUNK_CHARS / 3) {
                    splitIdx = idx + delim.length
                    break
                }
            }
            if (splitIdx <= 0) {
                val spaceIdx = window.lastIndexOf(' ')
                splitIdx = if (spaceIdx > 20) spaceIdx + 1 else MAX_CHUNK_CHARS
            }

            val part = remaining.substring(0, splitIdx).trim()
            if (part.isNotEmpty()) chunks.add(part)
            remaining = remaining.substring(splitIdx).trim()
        }

        if (remaining.isNotEmpty()) chunks.add(remaining)
        return chunks
    }

    /**
     * Splits raw plain text into paragraphs intelligently (double newlines preferred, falls back to single newlines).
     */
    fun splitPlainTextIntoParagraphs(rawText: String): List<String> {
        val normalized = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val blankLineBlocks = normalized.split(Regex("\n\\s*\n+"))
            .map { block ->
                // Join soft line-wraps within a paragraph into spaces
                block.lines().joinToString(" ") { it.trim() }.let(::normalizeWhitespace)
            }
            .filter { it.isNotEmpty() }

        // If the entire text came back as 1 giant block with many single newlines, split on single newlines instead
        return if (blankLineBlocks.size == 1 && normalized.count { it == '\n' } >= 2) {
            normalized.lines().map(::normalizeWhitespace).filter { it.isNotEmpty() }
        } else {
            blankLineBlocks
        }
    }
}
