package com.kokororeader.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.abs

class BookRepository(context: Context) {
    private val appContext = context.applicationContext
    private val db = BookDatabaseHelper(appContext)
    private val prefs = appContext.getSharedPreferences("kokoro_reader_prefs", Context.MODE_PRIVATE)

    private val _books = MutableStateFlow<List<Book>>(emptyList())
    val books: StateFlow<List<Book>> = _books.asStateFlow()

    val defaultVoiceId: Int
        get() = prefs.getInt(KEY_DEFAULT_VOICE, 3) // af_heart

    val defaultSpeed: Float
        get() = prefs.getFloat(KEY_DEFAULT_SPEED, 1.0f)

    val fontSizeSp: Float
        get() = prefs.getFloat(KEY_FONT_SIZE, 18f)

    fun saveDefaultVoice(voiceId: Int) {
        prefs.edit().putInt(KEY_DEFAULT_VOICE, voiceId).apply()
    }

    fun saveDefaultSpeed(speed: Float) {
        prefs.edit().putFloat(KEY_DEFAULT_SPEED, speed).apply()
    }

    fun saveFontSizeSp(sizeSp: Float) {
        prefs.edit().putFloat(KEY_FONT_SIZE, sizeSp.coerceIn(14f, 28f)).apply()
    }

    suspend fun refreshBooks() = withContext(Dispatchers.IO) {
        ensureSampleBookIfFirstLaunch()
        _books.value = db.getAllBooks()
    }

    suspend fun getBook(bookId: Long): Book? = withContext(Dispatchers.IO) {
        db.getBookById(bookId)
    }

    suspend fun getChapters(bookId: Long): List<Chapter> = withContext(Dispatchers.IO) {
        db.getChaptersForBook(bookId)
    }

    suspend fun getSegments(bookId: Long): List<TextSegment> = withContext(Dispatchers.IO) {
        db.getSegmentsForBook(bookId)
    }

    suspend fun saveBook(
        title: String,
        author: String,
        sourceType: String,
        chapters: List<Chapter>,
        segments: List<TextSegment>
    ): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val accent = abs(title.hashCode()) % 6
        val book = Book(
            title = title.ifBlank { "Untitled Book" },
            author = author.ifBlank {
                when (sourceType) {
                    "PASTE" -> "Pasted Text"
                    "TXT" -> "Text Document"
                    else -> "Unknown Author"
                }
            },
            sourceType = sourceType,
            totalSegments = segments.size,
            currentSegmentIndex = 0,
            voiceId = defaultVoiceId,
            speed = defaultSpeed,
            createdAt = now,
            lastOpenedAt = now,
            coverAccent = accent
        )
        val id = db.insertBookWithContent(book, chapters, segments)
        _books.value = db.getAllBooks()
        id
    }

    suspend fun saveProgress(bookId: Long, segmentIndex: Int) = withContext(Dispatchers.IO) {
        db.updateBookProgress(bookId, segmentIndex)
        _books.value = db.getAllBooks()
    }

    suspend fun saveBookVoiceAndSpeed(bookId: Long, voiceId: Int, speed: Float) = withContext(Dispatchers.IO) {
        saveDefaultVoice(voiceId)
        saveDefaultSpeed(speed)
        db.updateBookVoiceAndSpeed(bookId, voiceId, speed)
        _books.value = db.getAllBooks()
    }

    suspend fun markBookOpened(bookId: Long) = withContext(Dispatchers.IO) {
        db.updateLastOpened(bookId)
        _books.value = db.getAllBooks()
    }

    suspend fun deleteBook(bookId: Long) = withContext(Dispatchers.IO) {
        db.deleteBook(bookId)
        _books.value = db.getAllBooks()
    }

    private fun ensureSampleBookIfFirstLaunch() {
        if (prefs.getBoolean(KEY_SAMPLE_SEEDED, false)) return
        prefs.edit().putBoolean(KEY_SAMPLE_SEEDED, true).apply()
        if (db.getAllBooks().isNotEmpty()) return

        val sampleParagraphs = listOf(
            Triple(0, true, listOf("Welcome to SpeakerBook")),
            Triple(
                0,
                false,
                listOf(
                    "This short sample lets you try out the voices.",
                    "Tap any sentence on the screen to jump straight to that spot and start listening.",
                    "Use the Voice and Speed buttons below to pick your favorite narrator and reading pace."
                )
            ),
            Triple(1, true, listOf("Chapter 1: A Scandal in Bohemia")),
            Triple(
                1,
                false,
                listOf(
                    "To Sherlock Holmes she is always the woman.",
                    "I have seldom heard him mention her under any other name.",
                    "In his eyes she eclipses and predominates the whole of her sex."
                )
            ),
            Triple(
                1,
                false,
                listOf(
                    "It was not that he felt any emotion akin to love for Irene Adler.",
                    "All emotions, and that one particularly, were abhorrent to his cold, precise, but admirably balanced mind.",
                    "He was, I take it, the most perfect reasoning and observing machine that the world has seen."
                )
            ),
            Triple(
                1,
                false,
                listOf(
                    "One night — it was on the twentieth of March, 1888 — I was returning from a journey to a patient, when my way led me through Baker Street.",
                    "As I passed the well-remembered door, I was seized with a keen desire to see Holmes again.",
                    "His rooms were brilliantly lit, and even as I looked up, I saw his tall, spare figure pass twice in a dark silhouette against the blind."
                )
            )
        )

        val segments = mutableListOf<TextSegment>()
        val chapters = mutableListOf<Chapter>()
        var segIdx = 0
        var paraIdx = 0

        for ((chapterIdx, isHeading, sentences) in sampleParagraphs) {
            if (isHeading) {
                chapters.add(
                    Chapter(
                        chapterIndex = chapterIdx,
                        title = sentences.first(),
                        startSegmentIndex = segIdx
                    )
                )
            }
            for (sentence in sentences) {
                segments.add(
                    TextSegment(
                        segmentIndex = segIdx++,
                        paragraphIndex = paraIdx,
                        chapterIndex = chapterIdx,
                        text = sentence,
                        isHeading = isHeading
                    )
                )
            }
            paraIdx++
        }

        val now = System.currentTimeMillis()
        db.insertBookWithContent(
            book = Book(
                title = "Welcome & Sherlock Sample",
                author = "Arthur Conan Doyle",
                sourceType = "SAMPLE",
                totalSegments = segments.size,
                currentSegmentIndex = 0,
                voiceId = defaultVoiceId,
                speed = defaultSpeed,
                createdAt = now,
                lastOpenedAt = now,
                coverAccent = 2
            ),
            chapters = chapters,
            segments = segments
        )
    }

    companion object {
        private const val KEY_DEFAULT_VOICE = "default_voice_id"
        private const val KEY_DEFAULT_SPEED = "default_speed"
        private const val KEY_FONT_SIZE = "font_size_sp"
        private const val KEY_SAMPLE_SEEDED = "sample_seeded_v1"
    }
}
