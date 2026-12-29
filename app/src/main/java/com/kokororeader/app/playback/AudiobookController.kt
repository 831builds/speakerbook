package com.kokororeader.app.playback

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.kokororeader.app.data.Book
import com.kokororeader.app.data.BookRepository
import com.kokororeader.app.data.Chapter
import com.kokororeader.app.data.TextSegment
import com.kokororeader.app.tts.KokoroTtsEngine
import com.kokororeader.app.tts.KokoroVoices
import com.kokororeader.app.tts.SynthesizedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed interface EngineStatus {
    data object Idle : EngineStatus
    data class NeedsVoices(val problem: String? = null) : EngineStatus
    data class Downloading(val done: Long) : EngineStatus
    data class Preparing(val progress: Float, val label: String) : EngineStatus
    data object Ready : EngineStatus
    data class Error(val message: String) : EngineStatus
}

data class SpeechChunk(
    val chunkIndex: Int,
    val paragraphIndex: Int,
    val startSegmentIndex: Int,
    val endSegmentIndex: Int,
    val isHeading: Boolean,
    val text: String
)

data class PlaybackState(
    val engineStatus: EngineStatus = EngineStatus.Idle,
    val book: Book? = null,
    val chapters: List<Chapter> = emptyList(),
    val segments: List<TextSegment> = emptyList(),
    val chunks: List<SpeechChunk> = emptyList(),
    val currentSegmentIndex: Int = 0,
    val activeChunkStartIndex: Int = 0,
    val activeChunkEndIndex: Int = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val voiceId: Int = KokoroVoices.DEFAULT_VOICE_ID,
    val speed: Float = 1.0f,
    val previewingVoiceId: Int? = null,
    val errorMessage: String? = null
) {
    val currentSegment: TextSegment?
        get() = segments.getOrNull(currentSegmentIndex)

    val currentChunkIndex: Int
        get() = chunks.indexOfFirst {
            currentSegmentIndex in it.startSegmentIndex..it.endSegmentIndex
        }.coerceAtLeast(0)

    val currentChapter: Chapter?
        get() = chapters.lastOrNull { it.startSegmentIndex <= currentSegmentIndex } ?: chapters.firstOrNull()

    val progressFraction: Float
        get() = if (segments.size <= 1) 0f
        else (currentSegmentIndex.toFloat() / (segments.size - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
}

private data class QueuedChunk(
    val chunk: SpeechChunk,
    val audio: SynthesizedAudio?
)

class AudiobookController(
    private val context: Context,
    private val repository: BookRepository,
    private val ttsEngine: KokoroTtsEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow(
        PlaybackState(
            voiceId = repository.defaultVoiceId,
            speed = repository.defaultSpeed
        )
    )
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val sessionCounter = AtomicLong(0L)
    private var activeCancelFlag = AtomicBoolean(false)
    private var playbackJob: Job? = null
    private var previewJob: Job? = null
    private var downloadJob: Job? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    private var audioFocusRequest: AudioFocusRequest? = null
    private var resumeAfterTransientLoss = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeAfterTransientLoss = false
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (_state.value.isPlaying) {
                    resumeAfterTransientLoss = true
                    pause()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeAfterTransientLoss) {
                    resumeAfterTransientLoss = false
                    play()
                }
            }
        }
    }

    fun warmUpEngine() {
        if (_state.value.engineStatus is EngineStatus.Ready ||
            _state.value.engineStatus is EngineStatus.Preparing ||
            _state.value.engineStatus is EngineStatus.Downloading
        ) return

        scope.launch {
            try {
                ttsEngine.voiceFiles.adoptOldVoices()
                if (!ttsEngine.voiceFiles.isDownloaded()) {
                    _state.update { it.copy(engineStatus = EngineStatus.NeedsVoices()) }
                    return@launch
                }
                ttsEngine.ensureInitialized { progress, label ->
                    _state.update {
                        it.copy(engineStatus = EngineStatus.Preparing(progress, label))
                    }
                }
                _state.update { it.copy(engineStatus = EngineStatus.Ready, errorMessage = null) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize Kokoro-82M", e)
                _state.update {
                    it.copy(
                        engineStatus = EngineStatus.Error("Close the app and open it again. If that doesn't help, your phone may not have enough free memory."),
                        errorMessage = null
                    )
                }
            }
        }
    }

    /** Only ever called from a button, so nothing is downloaded without the person asking. */
    fun downloadVoices() {
        if (downloadJob?.isActive == true) return
        if (ttsEngine.voiceFiles.isDownloaded()) {
            _state.update { it.copy(engineStatus = EngineStatus.Idle) }
            return warmUpEngine()
        }
        _state.update { it.copy(engineStatus = EngineStatus.Downloading(0L), errorMessage = null) }
        downloadJob = scope.launch {
            try {
                var shown = 0L
                ttsEngine.voiceFiles.download { done, total ->
                    if (done - shown > 1_000_000 || done < shown || done == total) {
                        shown = done
                        _state.update { it.copy(engineStatus = EngineStatus.Downloading(done)) }
                    }
                }
                _state.update { it.copy(engineStatus = EngineStatus.Idle) }
                warmUpEngine()
            } catch (e: CancellationException) {
                _state.update { it.copy(engineStatus = EngineStatus.NeedsVoices()) }
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Voice download failed", e)
                _state.update { it.copy(engineStatus = EngineStatus.NeedsVoices(e.message ?: "The download stopped. Please try again.")) }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    /** True while there is nothing to read with yet. */
    private fun voicesMissing(): Boolean = _state.value.engineStatus.let {
        it is EngineStatus.NeedsVoices || it is EngineStatus.Downloading
    }

    suspend fun openBook(bookId: Long, autoPlay: Boolean = false) {
        val currentBookId = _state.value.book?.id
        if (currentBookId == bookId && _state.value.segments.isNotEmpty()) {
            if (autoPlay && !_state.value.isPlaying) {
                play()
            }
            return
        }

        // Pause whatever was playing previously and persist its spot
        if (_state.value.isPlaying) {
            pause()
        }

        val book = repository.getBook(bookId) ?: return
        val chapters = repository.getChapters(bookId)
        val segments = repository.getSegments(bookId)
        val chunks = buildSpeechChunks(segments)
        repository.markBookOpened(bookId)

        val safeIndex = book.currentSegmentIndex.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
        val initialChunk = chunks.firstOrNull { safeIndex in it.startSegmentIndex..it.endSegmentIndex }
            ?: chunks.firstOrNull()
        _state.update {
            it.copy(
                book = book,
                chapters = chapters,
                segments = segments,
                chunks = chunks,
                currentSegmentIndex = initialChunk?.startSegmentIndex ?: safeIndex,
                activeChunkStartIndex = initialChunk?.startSegmentIndex ?: safeIndex,
                activeChunkEndIndex = initialChunk?.endSegmentIndex ?: safeIndex,
                voiceId = book.voiceId,
                speed = book.speed,
                isPlaying = false,
                isBuffering = false,
                errorMessage = null
            )
        }

        if (autoPlay && chunks.isNotEmpty()) {
            play()
        }
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun play() {
        val snapshot = _state.value
        val book = snapshot.book ?: return
        if (snapshot.chunks.isEmpty()) return

        stopPreview()
        resumeAfterTransientLoss = false

        val startChunkIdx = snapshot.chunks.indexOfFirst {
            snapshot.currentSegmentIndex in it.startSegmentIndex..it.endSegmentIndex
        }.let { if (it >= 0) it else 0 }

        startPlaybackPipeline(
            bookId = book.id,
            chunks = snapshot.chunks,
            startChunkIndex = startChunkIdx,
            voiceId = snapshot.voiceId,
            speed = snapshot.speed
        )
    }

    fun pause() {
        cancelPipeline(clearPlaying = true)
        persistCurrentSpot()
        abandonAudioFocus()
        notifyServiceUpdate(stopForeground = false)
    }

    fun stopAndDismissService() {
        cancelPipeline(clearPlaying = true)
        persistCurrentSpot()
        abandonAudioFocus()
        val intent = Intent(context, AudiobookService::class.java).apply {
            action = AudiobookService.ACTION_STOP
        }
        context.startService(intent)
    }

    /**
     * Jump to the start of a paragraph tapped in the reader and start reading cleanly.
     */
    fun jumpToParagraph(paragraphIndex: Int, startReading: Boolean = true) {
        val snapshot = _state.value
        val targetChunk = snapshot.chunks.firstOrNull { it.paragraphIndex == paragraphIndex } ?: return
        jumpToChunk(targetChunk.chunkIndex, startReading = startReading)
    }

    /**
     * Jump to the chunk containing the given segmentIndex (e.g., chapter jump or progress slider).
     */
    fun jumpToSegment(segmentIndex: Int, startReading: Boolean = true) {
        val snapshot = _state.value
        if (snapshot.chunks.isEmpty()) return
        val clampedSeg = segmentIndex.coerceIn(0, (snapshot.segments.size - 1).coerceAtLeast(0))
        val targetIdx = snapshot.chunks.indexOfFirst {
            clampedSeg in it.startSegmentIndex..it.endSegmentIndex
        }.let { if (it >= 0) it else 0 }
        jumpToChunk(targetIdx, startReading = startReading)
    }

    private fun jumpToChunk(chunkIndex: Int, startReading: Boolean) {
        val snapshot = _state.value
        val book = snapshot.book ?: return
        if (snapshot.chunks.isEmpty()) return

        val clampedChunkIdx = chunkIndex.coerceIn(0, snapshot.chunks.lastIndex)
        val chunk = snapshot.chunks[clampedChunkIdx]
        _state.update {
            it.copy(
                currentSegmentIndex = chunk.startSegmentIndex,
                activeChunkStartIndex = chunk.startSegmentIndex,
                activeChunkEndIndex = chunk.endSegmentIndex,
                errorMessage = null
            )
        }
        scope.launch { repository.saveProgress(book.id, chunk.startSegmentIndex) }

        if (startReading || snapshot.isPlaying) {
            stopPreview()
            startPlaybackPipeline(
                bookId = book.id,
                chunks = snapshot.chunks,
                startChunkIndex = clampedChunkIdx,
                voiceId = snapshot.voiceId,
                speed = snapshot.speed
            )
        } else {
            notifyServiceUpdate(stopForeground = false)
        }
    }

    fun nextSentence() {
        val snapshot = _state.value
        if (snapshot.chunks.isEmpty()) return
        val nextChunk = (snapshot.currentChunkIndex + 1).coerceAtMost(snapshot.chunks.lastIndex)
        jumpToChunk(nextChunk, startReading = snapshot.isPlaying)
    }

    fun previousSentence() {
        val snapshot = _state.value
        if (snapshot.chunks.isEmpty()) return
        val prevChunk = (snapshot.currentChunkIndex - 1).coerceAtLeast(0)
        jumpToChunk(prevChunk, startReading = snapshot.isPlaying)
    }

    fun setVoice(voiceId: Int) {
        val snapshot = _state.value
        val wasPlaying = snapshot.isPlaying
        _state.update { it.copy(voiceId = voiceId) }
        val bookId = snapshot.book?.id
        scope.launch {
            if (bookId != null) {
                repository.saveBookVoiceAndSpeed(bookId, voiceId, snapshot.speed)
            } else {
                repository.saveDefaultVoice(voiceId)
            }
        }
        if (wasPlaying && bookId != null && snapshot.chunks.isNotEmpty()) {
            startPlaybackPipeline(
                bookId = bookId,
                chunks = snapshot.chunks,
                startChunkIndex = snapshot.currentChunkIndex,
                voiceId = voiceId,
                speed = snapshot.speed
            )
        }
    }

    fun setSpeed(speed: Float) {
        val clamped = (Math.round(speed * 20f) / 20f).coerceIn(0.6f, 2.0f)
        val snapshot = _state.value
        val wasPlaying = snapshot.isPlaying
        _state.update { it.copy(speed = clamped) }
        val bookId = snapshot.book?.id
        scope.launch {
            if (bookId != null) {
                repository.saveBookVoiceAndSpeed(bookId, snapshot.voiceId, clamped)
            } else {
                repository.saveDefaultSpeed(clamped)
            }
        }
        if (wasPlaying && bookId != null && snapshot.chunks.isNotEmpty()) {
            startPlaybackPipeline(
                bookId = bookId,
                chunks = snapshot.chunks,
                startChunkIndex = snapshot.currentChunkIndex,
                voiceId = snapshot.voiceId,
                speed = clamped
            )
        }
    }

    fun previewVoice(voiceId: Int) {
        if (voicesMissing()) return
        val wasPlaying = _state.value.isPlaying
        if (wasPlaying) {
            pause()
        }
        stopPreview()

        val voice = KokoroVoices.findById(voiceId)
        val cancelFlag = AtomicBoolean(false)
        previewJob = scope.launch(Dispatchers.Default) {
            _state.update { it.copy(previewingVoiceId = voiceId) }
            try {
                if (_state.value.engineStatus !is EngineStatus.Ready) {
                    ttsEngine.ensureInitialized { p, label ->
                        _state.update { it.copy(engineStatus = EngineStatus.Preparing(p, label)) }
                    }
                    _state.update { it.copy(engineStatus = EngineStatus.Ready) }
                }
                val sampleText = "Hello, I'm ${voice.displayName}. Tap any sentence in your book to begin listening."
                val audio = ttsEngine.synthesize(
                    text = sampleText,
                    voiceId = voiceId,
                    speed = _state.value.speed,
                    cancelled = cancelFlag
                )
                if (audio != null && isActive && !cancelFlag.get()) {
                    val track = createAudioTrack(audio.sampleRate)
                    activeAudioTrack = track
                    try {
                        track.play()
                        val speechFrames = writeSamplesChunked(track, audio.samples, cancelFlag)
                        if (!cancelFlag.get()) {
                            writeSilence(track, audio.sampleRate, 450, cancelFlag)
                            waitForPlaybackFrame(track, speechFrames, audio.sampleRate, cancelFlag)
                        }
                    } finally {
                        releaseTrack(track)
                    }
                }
            } catch (_: CancellationException) {
                cancelFlag.set(true)
            } catch (e: Exception) {
                Log.e(TAG, "Voice preview failed", e)
            } finally {
                _state.update {
                    if (it.previewingVoiceId == voiceId) it.copy(previewingVoiceId = null) else it
                }
            }
        }
    }

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        releaseActiveAudioTrack()
        _state.update { it.copy(previewingVoiceId = null) }
    }

    fun onBookDeleted(bookId: Long) {
        if (_state.value.book?.id == bookId) {
            stopAndDismissService()
            _state.update {
                it.copy(
                    book = null,
                    chapters = emptyList(),
                    segments = emptyList(),
                    chunks = emptyList(),
                    currentSegmentIndex = 0,
                    activeChunkStartIndex = 0,
                    activeChunkEndIndex = 0,
                    isPlaying = false,
                    isBuffering = false
                )
            }
        }
    }

    fun persistCurrentSpot() {
        val snapshot = _state.value
        val bookId = snapshot.book?.id ?: return
        val segIdx = snapshot.currentSegmentIndex
        scope.launch {
            repository.saveProgress(bookId, segIdx)
        }
    }

    private fun startPlaybackPipeline(
        bookId: Long,
        chunks: List<SpeechChunk>,
        startChunkIndex: Int,
        voiceId: Int,
        speed: Float
    ) {
        cancelPipeline(clearPlaying = false)

        if (voicesMissing()) {
            _state.update { it.copy(isPlaying = false, isBuffering = false, errorMessage = "Get the voices first, then press play.") }
            return
        }

        if (!requestAudioFocus()) {
            Log.w(TAG, "Audio focus denied, continuing cautiously")
        }

        val sessionId = sessionCounter.incrementAndGet()
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag

        val firstChunk = chunks.getOrNull(startChunkIndex) ?: return

        _state.update {
            it.copy(
                currentSegmentIndex = firstChunk.startSegmentIndex,
                activeChunkStartIndex = firstChunk.startSegmentIndex,
                activeChunkEndIndex = firstChunk.endSegmentIndex,
                isPlaying = true,
                isBuffering = true,
                errorMessage = null
            )
        }
        startForegroundService()

        playbackJob = scope.launch(Dispatchers.Default) {
            try {
                if (_state.value.engineStatus !is EngineStatus.Ready) {
                    ttsEngine.ensureInitialized { progress, label ->
                        _state.update { it.copy(engineStatus = EngineStatus.Preparing(progress, label)) }
                    }
                    _state.update { it.copy(engineStatus = EngineStatus.Ready) }
                }

                // 2-chunk lookahead channel for gapless paragraph-to-paragraph audiobook narration
                val audioQueue = Channel<QueuedChunk>(capacity = 2)

                val producer = launch(Dispatchers.Default) {
                    try {
                        for (idx in startChunkIndex until chunks.size) {
                            if (cancelFlag.get() || sessionCounter.get() != sessionId) break
                            val chunk = chunks[idx]
                            val audio = ttsEngine.synthesize(
                                text = chunk.text,
                                voiceId = voiceId,
                                speed = speed,
                                cancelled = cancelFlag
                            )
                            if (cancelFlag.get() || sessionCounter.get() != sessionId) break
                            audioQueue.send(QueuedChunk(chunk, audio))
                        }
                    } finally {
                        audioQueue.close()
                    }
                }

                var track: AudioTrack? = null
                var trackSampleRate = 0
                var totalFramesWritten = 0L

                try {
                    for (item in audioQueue) {
                        if (cancelFlag.get() || sessionCounter.get() != sessionId) break

                        val chunk = item.chunk
                        _state.update {
                            it.copy(
                                currentSegmentIndex = chunk.startSegmentIndex,
                                activeChunkStartIndex = chunk.startSegmentIndex,
                                activeChunkEndIndex = chunk.endSegmentIndex,
                                isBuffering = false
                            )
                        }
                        scope.launch { repository.saveProgress(bookId, chunk.startSegmentIndex) }
                        notifyServiceUpdate(stopForeground = false)

                        val audio = item.audio
                        if (audio != null && audio.samples.isNotEmpty()) {
                            if (track == null || trackSampleRate != audio.sampleRate) {
                                track?.let { old ->
                                    waitForPlaybackFrame(old, totalFramesWritten, trackSampleRate, cancelFlag)
                                    releaseTrack(old)
                                }
                                track = createAudioTrack(audio.sampleRate)
                                trackSampleRate = audio.sampleRate
                                totalFramesWritten = 0L
                                activeAudioTrack = track
                                track.play()
                            }

                            val written = writeSamplesChunked(track, audio.samples, cancelFlag)
                            totalFramesWritten += written
                            val speechEndFrame = totalFramesWritten

                            if (cancelFlag.get() || sessionCounter.get() != sessionId) break

                            // Only insert natural pauses at real paragraph / heading boundaries
                            val nextChunk = chunks.getOrNull(chunk.chunkIndex + 1)
                            val pauseMs = when {
                                nextChunk == null -> 500
                                chunk.isHeading -> 460
                                nextChunk.paragraphIndex != chunk.paragraphIndex -> 340
                                else -> 80 // Continuation of an extra-long paragraph
                            }
                            totalFramesWritten += writeSilence(track, audio.sampleRate, pauseMs, cancelFlag)

                            waitForPlaybackFrame(track, speechEndFrame, audio.sampleRate, cancelFlag)
                        }
                    }

                    val finalTrack = track
                    if (finalTrack != null && !cancelFlag.get() && sessionCounter.get() == sessionId) {
                        waitForPlaybackFrame(finalTrack, totalFramesWritten, trackSampleRate, cancelFlag)
                    }
                } finally {
                    track?.let { releaseTrack(it) }
                }

                producer.cancel()

                // Reached end of book naturally
                if (!cancelFlag.get() && sessionCounter.get() == sessionId) {
                    _state.update { it.copy(isPlaying = false, isBuffering = false) }
                    persistCurrentSpot()
                    abandonAudioFocus()
                    notifyServiceUpdate(stopForeground = false)
                }
            } catch (_: CancellationException) {
                cancelFlag.set(true)
            } catch (e: Exception) {
                Log.e(TAG, "Playback error", e)
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "Playback error: ${e.message}"
                    )
                }
                notifyServiceUpdate(stopForeground = false)
            } finally {
                if (sessionCounter.get() == sessionId) {
                    releaseActiveAudioTrack()
                }
            }
        }
    }

    private fun cancelPipeline(clearPlaying: Boolean) {
        sessionCounter.incrementAndGet()
        activeCancelFlag.set(true)
        playbackJob?.cancel()
        playbackJob = null
        releaseActiveAudioTrack()
        if (clearPlaying) {
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
        }
    }

    private fun createAudioTrack(sampleRate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(8192)

        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun writeSamplesChunked(
        track: AudioTrack,
        samples: FloatArray,
        cancelFlag: AtomicBoolean
    ): Long {
        var offset = 0
        val chunkSize = 1024
        while (offset < samples.size && !cancelFlag.get()) {
            val count = minOf(chunkSize, samples.size - offset)
            val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            offset += written
        }
        return offset.toLong()
    }

    private fun writeSilence(
        track: AudioTrack,
        sampleRate: Int,
        durationMs: Int,
        cancelFlag: AtomicBoolean
    ): Long {
        val totalFrames = (sampleRate.toLong() * durationMs / 1000L).toInt().coerceAtLeast(0)
        if (totalFrames == 0 || cancelFlag.get()) return 0L
        val zeros = FloatArray(minOf(totalFrames, 2048))
        var writtenTotal = 0L
        while (writtenTotal < totalFrames && !cancelFlag.get()) {
            val count = minOf(zeros.size, (totalFrames - writtenTotal).toInt())
            val written = track.write(zeros, 0, count, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) break
            writtenTotal += written
        }
        return writtenTotal
    }

    private suspend fun waitForPlaybackFrame(
        track: AudioTrack,
        targetFrame: Long,
        sampleRate: Int,
        cancelFlag: AtomicBoolean
    ) {
        if (targetFrame <= 0L || sampleRate <= 0 || cancelFlag.get()) return
        val startHead = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        val remainingFrames = (targetFrame - startHead).coerceAtLeast(0L)
        if (remainingFrames <= 0L) return

        val expectedMs = (remainingFrames * 1000L) / sampleRate
        val deadline = System.currentTimeMillis() + expectedMs + 800L

        while (!cancelFlag.get() && System.currentTimeMillis() < deadline) {
            val head = try {
                track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            } catch (_: Exception) {
                break
            }
            if (head >= targetFrame) break
            delay(20L)
        }
    }

    private fun releaseTrack(track: AudioTrack) {
        try {
            if (activeCancelFlag.get()) {
                track.pause()
                track.flush()
            }
            track.stop()
        } catch (_: Exception) {
        }
        try {
            track.release()
        } catch (_: Exception) {
        }
        if (activeAudioTrack === track) {
            activeAudioTrack = null
        }
    }

    private fun releaseActiveAudioTrack() {
        val track = activeAudioTrack
        activeAudioTrack = null
        if (track != null) {
            try {
                track.pause()
                track.flush()
                track.stop()
            } catch (_: Exception) {
            }
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
    }

    private fun startForegroundService() {
        try {
            val intent = Intent(context, AudiobookService::class.java).apply {
                action = AudiobookService.ACTION_START_OR_UPDATE
            }
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start foreground service: ${e.message}")
        }
    }

    private fun notifyServiceUpdate(stopForeground: Boolean) {
        try {
            val intent = Intent(context, AudiobookService::class.java).apply {
                action = if (stopForeground) AudiobookService.ACTION_STOP else AudiobookService.ACTION_UPDATE
            }
            context.startService(intent)
        } catch (_: Exception) {
        }
    }

    /**
     * Groups book segments into full paragraphs (Kokoro-82M's ~180-360 char prosody sweet spot).
     * Extra-long paragraphs (>360 chars) are balanced across sentence boundaries to stay well under
     * Kokoro's 510-phoneme limit without creating short trailing orphan fragments.
     */
    private fun buildSpeechChunks(segments: List<TextSegment>): List<SpeechChunk> {
        if (segments.isEmpty()) return emptyList()

        val byParagraph = segments.groupBy { it.paragraphIndex }.entries.sortedBy { it.key }
        val result = mutableListOf<SpeechChunk>()
        var chunkIdx = 0

        for ((paraIdx, paraSegments) in byParagraph) {
            val isHeading = paraSegments.first().isHeading
            val fullText = paraSegments.joinToString(" ") { it.text.trim() }.trim()
            if (fullText.isEmpty()) continue

            if (isHeading || fullText.length <= MAX_PARAGRAPH_CHUNK_CHARS || paraSegments.size == 1) {
                result.add(
                    SpeechChunk(
                        chunkIndex = chunkIdx++,
                        paragraphIndex = paraIdx,
                        startSegmentIndex = paraSegments.first().segmentIndex,
                        endSegmentIndex = paraSegments.last().segmentIndex,
                        isHeading = isHeading,
                        text = fullText
                    )
                )
            } else {
                // Split very long paragraphs evenly at sentence boundaries
                val targetPieces = ((fullText.length + MAX_PARAGRAPH_CHUNK_CHARS - 1) / MAX_PARAGRAPH_CHUNK_CHARS)
                    .coerceAtLeast(2)
                val targetChars = (fullText.length / targetPieces).coerceIn(180, MAX_PARAGRAPH_CHUNK_CHARS)

                var bucket = mutableListOf<TextSegment>()
                var bucketLen = 0

                for (seg in paraSegments) {
                    val segLen = seg.text.length
                    val wouldOverflowHard = bucket.isNotEmpty() && (bucketLen + 1 + segLen > MAX_PARAGRAPH_CHUNK_CHARS)
                    val reachedBalancedTarget = bucket.isNotEmpty() && (bucketLen >= targetChars) && (bucketLen + 1 + segLen > targetChars + 60)

                    if (wouldOverflowHard || reachedBalancedTarget) {
                        result.add(
                            SpeechChunk(
                                chunkIndex = chunkIdx++,
                                paragraphIndex = paraIdx,
                                startSegmentIndex = bucket.first().segmentIndex,
                                endSegmentIndex = bucket.last().segmentIndex,
                                isHeading = false,
                                text = bucket.joinToString(" ") { it.text.trim() }
                            )
                        )
                        bucket = mutableListOf(seg)
                        bucketLen = segLen
                    } else {
                        bucket.add(seg)
                        bucketLen += (if (bucket.size > 1) 1 else 0) + segLen
                    }
                }

                if (bucket.isNotEmpty()) {
                    result.add(
                        SpeechChunk(
                            chunkIndex = chunkIdx++,
                            paragraphIndex = paraIdx,
                            startSegmentIndex = bucket.first().segmentIndex,
                            endSegmentIndex = bucket.last().segmentIndex,
                            isHeading = false,
                            text = bucket.joinToString(" ") { it.text.trim() }
                        )
                    )
                }
            }
        }
        return result
    }

    companion object {
        private const val TAG = "AudiobookController"
        private const val MAX_PARAGRAPH_CHUNK_CHARS = 360
    }
}
