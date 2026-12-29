package com.kokororeader.app.parser

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.kokororeader.app.data.BookRepository
import com.kokororeader.app.data.Chapter
import com.kokororeader.app.data.TextSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream

class BookImporter(
    private val context: Context,
    private val repository: BookRepository
) {
    suspend fun importFromUri(uri: Uri): Long = withContext(Dispatchers.IO) {
        val fileName = queryDisplayName(uri) ?: "Imported Book"
        val cleanTitle = fileName.substringBeforeLast('.').ifBlank { fileName }
        val lowerName = fileName.lowercase()

        val rawInput = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Could not open the selected file.")

        BufferedInputStream(rawInput).use { bis ->
            bis.mark(8)
            val header = ByteArray(4)
            val read = bis.read(header)
            bis.reset()

            val isZip = read >= 4 &&
                header[0] == 'P'.code.toByte() &&
                header[1] == 'K'.code.toByte() &&
                header[2] == 3.toByte() &&
                header[3] == 4.toByte()

            val isEpub = lowerName.endsWith(".epub") || isZip

            if (isEpub) {
                val parsed = EpubParser.parse(bis, fallbackTitle = cleanTitle)
                repository.saveBook(
                    title = parsed.title,
                    author = parsed.author,
                    sourceType = "EPUB",
                    chapters = parsed.chapters,
                    segments = parsed.segments
                )
            } else {
                // Plain text / markdown / text-compatible file
                if (looksBinary(header, read)) {
                    throw IllegalArgumentException("SpeakerBook can open EPUB and plain text files. This looks like something else.")
                }
                val text = String(bis.readUpTo(MAX_TEXT_BYTES), Charsets.UTF_8)
                if (text.isBlank()) {
                    throw IllegalArgumentException("The selected file is empty.")
                }
                val (chapters, segments) = buildPlainTextSegments(cleanTitle, text)
                if (segments.isEmpty()) {
                    throw IllegalArgumentException("No readable sentences found in this text file.")
                }
                repository.saveBook(
                    title = cleanTitle,
                    author = "Text File",
                    sourceType = "TXT",
                    chapters = chapters,
                    segments = segments
                )
            }
        }
    }

    suspend fun importPastedText(titleInput: String, rawText: String): Long = withContext(Dispatchers.IO) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Please paste or enter some text first.")
        }

        val autoTitle = titleInput.trim().ifEmpty {
            trimmed.lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?.split(Regex("\\s+"))
                ?.take(7)
                ?.joinToString(" ")
                ?.take(56)
                ?: "Pasted Reading"
        }

        val (chapters, segments) = buildPlainTextSegments(autoTitle, trimmed)
        if (segments.isEmpty()) {
            throw IllegalArgumentException("No readable text found.")
        }

        repository.saveBook(
            title = autoTitle,
            author = "Pasted Text",
            sourceType = "PASTE",
            chapters = chapters,
            segments = segments
        )
    }

    private fun buildPlainTextSegments(title: String, rawText: String): Pair<List<Chapter>, List<TextSegment>> {
        val paragraphs = TextSplitter.splitPlainTextIntoParagraphs(rawText)
        val segments = mutableListOf<TextSegment>()
        var segIdx = 0
        var paraIdx = 0

        for (para in paragraphs) {
            val sentences = TextSplitter.splitIntoSentences(para)
            if (sentences.isEmpty()) continue
            for (sentence in sentences) {
                segments.add(
                    TextSegment(
                        segmentIndex = segIdx++,
                        paragraphIndex = paraIdx,
                        chapterIndex = 0,
                        text = sentence,
                        isHeading = false
                    )
                )
            }
            paraIdx++
        }

        val chapters = if (segments.isNotEmpty()) {
            listOf(Chapter(chapterIndex = 0, title = title, startSegmentIndex = 0))
        } else {
            emptyList()
        }

        return chapters to segments
    }

    private fun java.io.InputStream.readUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = read(buffer)
            if (count == -1) return out.toByteArray()
            if (out.size() + count > limit) throw IllegalArgumentException("That file is too big to open.")
            out.write(buffer, 0, count)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Exception) {
            null
        }
    }

    /** PDFs, Office files, pictures and the like would only turn into gibberish. */
    private fun looksBinary(header: ByteArray, read: Int): Boolean {
        val start = String(header, 0, read.coerceAtLeast(0), Charsets.ISO_8859_1)
        return start.startsWith("%PDF") || start.any { it.code == 0 }
    }

    private companion object {
        const val MAX_TEXT_BYTES = 20 * 1024 * 1024
    }
}
