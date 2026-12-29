package com.kokororeader.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class BookDatabaseHelper(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE books (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                author TEXT NOT NULL,
                source_type TEXT NOT NULL,
                total_segments INTEGER NOT NULL,
                current_segment_index INTEGER NOT NULL DEFAULT 0,
                voice_id INTEGER NOT NULL DEFAULT 3,
                speed REAL NOT NULL DEFAULT 1.0,
                created_at INTEGER NOT NULL,
                last_opened_at INTEGER NOT NULL,
                cover_accent INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE chapters (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                book_id INTEGER NOT NULL,
                chapter_index INTEGER NOT NULL,
                title TEXT NOT NULL,
                start_segment_index INTEGER NOT NULL,
                FOREIGN KEY(book_id) REFERENCES books(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_chapters_book ON chapters(book_id, chapter_index)")

        db.execSQL(
            """
            CREATE TABLE segments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                book_id INTEGER NOT NULL,
                segment_index INTEGER NOT NULL,
                paragraph_index INTEGER NOT NULL,
                chapter_index INTEGER NOT NULL,
                text TEXT NOT NULL,
                is_heading INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(book_id) REFERENCES books(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_segments_book ON segments(book_id, segment_index)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 initial schema
    }

    fun insertBookWithContent(
        book: Book,
        chapters: List<Chapter>,
        segments: List<TextSegment>
    ): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val bookValues = ContentValues().apply {
                put("title", book.title)
                put("author", book.author)
                put("source_type", book.sourceType)
                put("total_segments", segments.size)
                put("current_segment_index", book.currentSegmentIndex.coerceIn(0, (segments.size - 1).coerceAtLeast(0)))
                put("voice_id", book.voiceId)
                put("speed", book.speed)
                put("created_at", book.createdAt)
                put("last_opened_at", book.lastOpenedAt)
                put("cover_accent", book.coverAccent)
            }
            val bookId = db.insertOrThrow("books", null, bookValues)

            val chapterStmt = db.compileStatement(
                "INSERT INTO chapters (book_id, chapter_index, title, start_segment_index) VALUES (?, ?, ?, ?)"
            )
            for (ch in chapters) {
                chapterStmt.clearBindings()
                chapterStmt.bindLong(1, bookId)
                chapterStmt.bindLong(2, ch.chapterIndex.toLong())
                chapterStmt.bindString(3, ch.title)
                chapterStmt.bindLong(4, ch.startSegmentIndex.toLong())
                chapterStmt.executeInsert()
            }
            chapterStmt.close()

            val segStmt = db.compileStatement(
                "INSERT INTO segments (book_id, segment_index, paragraph_index, chapter_index, text, is_heading) VALUES (?, ?, ?, ?, ?, ?)"
            )
            for (seg in segments) {
                segStmt.clearBindings()
                segStmt.bindLong(1, bookId)
                segStmt.bindLong(2, seg.segmentIndex.toLong())
                segStmt.bindLong(3, seg.paragraphIndex.toLong())
                segStmt.bindLong(4, seg.chapterIndex.toLong())
                segStmt.bindString(5, seg.text)
                segStmt.bindLong(6, if (seg.isHeading) 1L else 0L)
                segStmt.executeInsert()
            }
            segStmt.close()

            db.setTransactionSuccessful()
            return bookId
        } finally {
            db.endTransaction()
        }
    }

    fun getAllBooks(): List<Book> {
        val result = mutableListOf<Book>()
        readableDatabase.rawQuery(
            "SELECT id, title, author, source_type, total_segments, current_segment_index, voice_id, speed, created_at, last_opened_at, cover_accent FROM books ORDER BY last_opened_at DESC, created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    Book(
                        id = c.getLong(0),
                        title = c.getString(1),
                        author = c.getString(2),
                        sourceType = c.getString(3),
                        totalSegments = c.getInt(4),
                        currentSegmentIndex = c.getInt(5),
                        voiceId = c.getInt(6),
                        speed = c.getFloat(7),
                        createdAt = c.getLong(8),
                        lastOpenedAt = c.getLong(9),
                        coverAccent = c.getInt(10)
                    )
                )
            }
        }
        return result
    }

    fun getBookById(bookId: Long): Book? {
        readableDatabase.rawQuery(
            "SELECT id, title, author, source_type, total_segments, current_segment_index, voice_id, speed, created_at, last_opened_at, cover_accent FROM books WHERE id = ?",
            arrayOf(bookId.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return Book(
                    id = c.getLong(0),
                    title = c.getString(1),
                    author = c.getString(2),
                    sourceType = c.getString(3),
                    totalSegments = c.getInt(4),
                    currentSegmentIndex = c.getInt(5),
                    voiceId = c.getInt(6),
                    speed = c.getFloat(7),
                    createdAt = c.getLong(8),
                    lastOpenedAt = c.getLong(9),
                    coverAccent = c.getInt(10)
                )
            }
        }
        return null
    }

    fun getChaptersForBook(bookId: Long): List<Chapter> {
        val list = mutableListOf<Chapter>()
        readableDatabase.rawQuery(
            "SELECT id, book_id, chapter_index, title, start_segment_index FROM chapters WHERE book_id = ? ORDER BY chapter_index ASC",
            arrayOf(bookId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    Chapter(
                        id = c.getLong(0),
                        bookId = c.getLong(1),
                        chapterIndex = c.getInt(2),
                        title = c.getString(3),
                        startSegmentIndex = c.getInt(4)
                    )
                )
            }
        }
        return list
    }

    fun getSegmentsForBook(bookId: Long): List<TextSegment> {
        val list = mutableListOf<TextSegment>()
        readableDatabase.rawQuery(
            "SELECT id, book_id, segment_index, paragraph_index, chapter_index, text, is_heading FROM segments WHERE book_id = ? ORDER BY segment_index ASC",
            arrayOf(bookId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TextSegment(
                        id = c.getLong(0),
                        bookId = c.getLong(1),
                        segmentIndex = c.getInt(2),
                        paragraphIndex = c.getInt(3),
                        chapterIndex = c.getInt(4),
                        text = c.getString(5),
                        isHeading = c.getInt(6) == 1
                    )
                )
            }
        }
        return list
    }

    fun updateBookProgress(bookId: Long, segmentIndex: Int, lastOpenedAt: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("current_segment_index", segmentIndex.coerceAtLeast(0))
            put("last_opened_at", lastOpenedAt)
        }
        writableDatabase.update("books", values, "id = ?", arrayOf(bookId.toString()))
    }

    fun updateBookVoiceAndSpeed(bookId: Long, voiceId: Int, speed: Float) {
        val values = ContentValues().apply {
            put("voice_id", voiceId)
            put("speed", speed)
        }
        writableDatabase.update("books", values, "id = ?", arrayOf(bookId.toString()))
    }

    fun updateLastOpened(bookId: Long, timestamp: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("last_opened_at", timestamp)
        }
        writableDatabase.update("books", values, "id = ?", arrayOf(bookId.toString()))
    }

    fun deleteBook(bookId: Long) {
        writableDatabase.delete("books", "id = ?", arrayOf(bookId.toString()))
    }

    companion object {
        private const val DB_NAME = "kokoro_reader.db"
        private const val DB_VERSION = 1
    }
}
