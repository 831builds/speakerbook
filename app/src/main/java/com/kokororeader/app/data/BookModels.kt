package com.kokororeader.app.data

data class Book(
    val id: Long = 0L,
    val title: String,
    val author: String,
    val sourceType: String, // "EPUB", "TXT", "PASTE", "SAMPLE"
    val totalSegments: Int,
    val currentSegmentIndex: Int = 0,
    val voiceId: Int = 3, // af_heart
    val speed: Float = 1.0f,
    val createdAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = System.currentTimeMillis(),
    val coverAccent: Int = 0
) {
    val progressFraction: Float
        get() = if (totalSegments <= 1) 0f else (currentSegmentIndex.toFloat() / (totalSegments - 1).coerceAtLeast(1)).coerceIn(0f, 1f)

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

data class Chapter(
    val id: Long = 0L,
    val bookId: Long = 0L,
    val chapterIndex: Int,
    val title: String,
    val startSegmentIndex: Int
)

data class TextSegment(
    val id: Long = 0L,
    val bookId: Long = 0L,
    val segmentIndex: Int,
    val paragraphIndex: Int,
    val chapterIndex: Int,
    val text: String,
    val isHeading: Boolean = false
)

data class ParagraphGroup(
    val paragraphIndex: Int,
    val chapterIndex: Int,
    val isHeading: Boolean,
    val segments: List<TextSegment>
)
