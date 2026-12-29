package com.kokororeader.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kokororeader.app.data.ParagraphGroup
import com.kokororeader.app.playback.EngineStatus
import com.kokororeader.app.playback.PlaybackState
import com.kokororeader.app.tts.KokoroVoices
import com.kokororeader.app.ui.VoiceSetupCard
import com.kokororeader.app.ui.theme.ActiveSentenceHighlightDark
import com.kokororeader.app.ui.theme.ActiveSentenceHighlightLight
import kotlinx.coroutines.launch

@Composable
fun ReaderScreen(
    playbackState: PlaybackState,
    fontSizeSp: Float,
    onDownloadVoices: () -> Unit,
    onCancelDownload: () -> Unit,
    onBack: () -> Unit,
    onParagraphTapped: (Int) -> Unit,
    onSeekToSegment: (Int) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPreviousSentence: () -> Unit,
    onNextSentence: () -> Unit,
    onSelectVoice: (Int) -> Unit,
    onPreviewVoice: (Int) -> Unit,
    onStopPreview: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onChangeFontSize: (Float) -> Unit
) {
    val book = playbackState.book
    val paragraphs = remember(playbackState.segments) {
        playbackState.segments
            .groupBy { it.paragraphIndex }
            .entries
            .sortedBy { it.key }
            .map { (paraIdx, segs) ->
                ParagraphGroup(
                    paragraphIndex = paraIdx,
                    chapterIndex = segs.first().chapterIndex,
                    isHeading = segs.first().isHeading,
                    segments = segs
                )
            }
    }

    val activeParagraphListIndex = remember(paragraphs, playbackState.currentSegmentIndex) {
        paragraphs.indexOfFirst { group ->
            group.segments.any { it.segmentIndex == playbackState.currentSegmentIndex }
        }.coerceAtLeast(0)
    }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var showVoiceSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showChapterSheet by remember { mutableStateOf(false) }
    var hasDoneInitialScroll by remember(book?.id) { mutableStateOf(false) }

    // Scroll straight to saved reading spot when opening a book
    LaunchedEffect(book?.id, paragraphs.size) {
        if (paragraphs.isNotEmpty() && !hasDoneInitialScroll) {
            hasDoneInitialScroll = true
            // +1 accounts for the instruction header item at index 0
            listState.scrollToItem((activeParagraphListIndex + 1).coerceAtLeast(0))
        }
    }

    // Smoothly keep the active sentence in view during playback
    val isActiveVisible by remember {
        derivedStateOf {
            val targetItem = activeParagraphListIndex + 1
            listState.layoutInfo.visibleItemsInfo.any { it.index == targetItem }
        }
    }

    LaunchedEffect(activeParagraphListIndex, playbackState.isPlaying) {
        if (paragraphs.isEmpty() || !hasDoneInitialScroll) return@LaunchedEffect
        val targetItem = activeParagraphListIndex + 1
        val visible = listState.layoutInfo.visibleItemsInfo
        val isNear = visible.any { kotlin.math.abs(it.index - targetItem) <= 2 }
        if (playbackState.isPlaying && isNear) {
            listState.animateScrollToItem(index = targetItem, scrollOffset = -120)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to Library"
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = book?.title ?: "Reader",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subtitle = playbackState.currentChapter?.title
                                ?: book?.author
                                ?: ""
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (playbackState.chapters.size > 1) {
                            IconButton(onClick = { showChapterSheet = true }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.List,
                                    contentDescription = "Chapters"
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                val nextSize = when {
                                    fontSizeSp < 18f -> 18f
                                    fontSizeSp < 21f -> 21f
                                    fontSizeSp < 24f -> 24f
                                    else -> 16f
                                }
                                onChangeFontSize(nextSize)
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FormatSize,
                                contentDescription = "Text size"
                            )
                        }
                    }

                    if (playbackState.engineStatus is EngineStatus.Preparing) {
                        LinearProgressIndicator(
                            progress = { playbackState.engineStatus.progress.coerceIn(0.05f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    }
                }
            }
        },
        bottomBar = {
            PlayerControlDock(
                playbackState = playbackState,
                onSeekToSegment = onSeekToSegment,
                onTogglePlayPause = onTogglePlayPause,
                onPrev = onPreviousSentence,
                onNext = onNextSentence,
                onOpenVoicePicker = { showVoiceSheet = true },
                onOpenSpeedPicker = { showSpeedSheet = true }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val needsSetup = playbackState.engineStatus.let {
                it is EngineStatus.NeedsVoices || it is EngineStatus.Downloading || it is EngineStatus.Error
            }
            Column(Modifier.fillMaxSize()) {
            if (needsSetup) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    VoiceSetupCard(playbackState.engineStatus, onDownloadVoices, onCancelDownload)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "hint_banner") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Tap any paragraph below to start reading from there.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }

                itemsIndexed(
                    items = paragraphs,
                    key = { _, group -> group.paragraphIndex }
                ) { _, group ->
                    InteractiveParagraph(
                        group = group,
                        activeStartSegmentIndex = playbackState.activeChunkStartIndex,
                        activeEndSegmentIndex = playbackState.activeChunkEndIndex,
                        fontSizeSp = fontSizeSp,
                        onParagraphTapped = { onParagraphTapped(group.paragraphIndex) }
                    )
                }

                item(key = "bottom_spacer") {
                    Spacer(Modifier.height(48.dp))
                }
            }
            }

            // Floating "Jump back to current spot" button when user scrolls away
            AnimatedVisibility(
                visible = paragraphs.isNotEmpty() && !isActiveVisible,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            listState.animateScrollToItem((activeParagraphListIndex + 1).coerceAtLeast(0))
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "Jump to current reading spot"
                    )
                }
            }
        }
    }

    if (showVoiceSheet) {
        VoicePickerSheet(
            selectedVoiceId = playbackState.voiceId,
            previewingVoiceId = playbackState.previewingVoiceId,
            onSelectVoice = onSelectVoice,
            onPreviewVoice = onPreviewVoice,
            onStopPreview = onStopPreview,
            onDismiss = { showVoiceSheet = false }
        )
    }

    if (showSpeedSheet) {
        SpeedPickerSheet(
            currentSpeed = playbackState.speed,
            onSpeedChange = onSelectSpeed,
            onDismiss = { showSpeedSheet = false }
        )
    }

    if (showChapterSheet) {
        ChapterPickerSheet(
            chapters = playbackState.chapters,
            currentChapterIndex = playbackState.currentChapter?.chapterIndex ?: 0,
            onSelectChapter = { chapter ->
                onSeekToSegment(chapter.startSegmentIndex)
            },
            onDismiss = { showChapterSheet = false }
        )
    }
}

@Composable
private fun InteractiveParagraph(
    group: ParagraphGroup,
    activeStartSegmentIndex: Int,
    activeEndSegmentIndex: Int,
    fontSizeSp: Float,
    onParagraphTapped: () -> Unit
) {
    val dark = isSystemInDarkTheme()
    val highlightBg = if (dark) ActiveSentenceHighlightDark else ActiveSentenceHighlightLight
    val highlightTextColor = MaterialTheme.colorScheme.onBackground
    val normalTextColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.90f)

    val annotatedText = remember(group, activeStartSegmentIndex, activeEndSegmentIndex, dark) {
        buildAnnotatedString {
            group.segments.forEachIndexed { idx, seg ->
                val isActive = seg.segmentIndex in activeStartSegmentIndex..activeEndSegmentIndex
                if (isActive) {
                    withStyle(
                        SpanStyle(
                            background = highlightBg,
                            color = highlightTextColor,
                            fontWeight = FontWeight.Medium
                        )
                    ) {
                        append(seg.text)
                    }
                } else {
                    withStyle(SpanStyle(color = normalTextColor)) {
                        append(seg.text)
                    }
                }
                if (idx < group.segments.lastIndex) {
                    val nextActive = group.segments[idx + 1].segmentIndex in activeStartSegmentIndex..activeEndSegmentIndex
                    if (isActive && nextActive) {
                        withStyle(SpanStyle(background = highlightBg)) {
                            append(" ")
                        }
                    } else {
                        append(" ")
                    }
                }
            }
        }
    }

    val textStyle = if (group.isHeading) {
        MaterialTheme.typography.titleLarge.copy(
            fontFamily = FontFamily.Serif,
            fontSize = (fontSizeSp + 4f).sp,
            lineHeight = ((fontSizeSp + 4f) * 1.35f).sp,
            fontWeight = FontWeight.Bold
        )
    } else {
        MaterialTheme.typography.bodyLarge.copy(
            fontFamily = FontFamily.Serif,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.6f).sp
        )
    }

    Text(
        text = annotatedText,
        style = textStyle,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (group.isHeading) 10.dp else 0.dp)
            .pointerInput(group.paragraphIndex) {
                detectTapGestures {
                    onParagraphTapped()
                }
            }
    )
}

@Composable
private fun PlayerControlDock(
    playbackState: PlaybackState,
    onSeekToSegment: (Int) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenVoicePicker: () -> Unit,
    onOpenSpeedPicker: () -> Unit
) {
    val totalChunks = playbackState.chunks.size
    val currentChunkIdx = playbackState.currentChunkIndex
    val currentVoice = KokoroVoices.findById(playbackState.voiceId)
    var sliderDragging by remember { mutableStateOf(false) }
    var sliderPosition by remember(currentChunkIdx) {
        mutableFloatStateOf(currentChunkIdx.toFloat())
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!playbackState.errorMessage.isNullOrBlank()) {
                Text(
                    text = playbackState.errorMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2
                )
            }

            // Progress scrubber
            if (totalChunks > 1) {
                val displayIndex = if (sliderDragging) sliderPosition.toInt() else currentChunkIdx
                val pct = ((displayIndex.toFloat() / (totalChunks - 1).coerceAtLeast(1)) * 100f).toInt().coerceIn(0, 100)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Paragraph ${displayIndex + 1} of $totalChunks",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Slider(
                    value = if (sliderDragging) sliderPosition else currentChunkIdx.toFloat(),
                    onValueChange = {
                        sliderDragging = true
                        sliderPosition = it
                    },
                    onValueChangeFinished = {
                        sliderDragging = false
                        val targetChunk = playbackState.chunks.getOrNull(sliderPosition.toInt())
                        if (targetChunk != null) {
                            onSeekToSegment(targetChunk.startSegmentIndex)
                        }
                    },
                    valueRange = 0f..(totalChunks - 1).toFloat(),
                    modifier = Modifier.height(28.dp)
                )
            }

            // Main Transport Controls: Prev | Big Play/Pause | Next
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Voice button
                FilledTonalButton(
                    onClick = onOpenVoicePicker,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.width(104.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RecordVoiceOver,
                        contentDescription = "Voice",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = currentVoice.displayName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                // Previous paragraph
                IconButton(
                    onClick = onPrev,
                    enabled = currentChunkIdx > 0
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous paragraph",
                        modifier = Modifier.size(30.dp)
                    )
                }

                // Big Play / Pause Button
                FilledIconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(62.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    if (playbackState.isBuffering && playbackState.isPlaying) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(26.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                // Next paragraph
                IconButton(
                    onClick = onNext,
                    enabled = currentChunkIdx < totalChunks - 1
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next paragraph",
                        modifier = Modifier.size(30.dp)
                    )
                }

                // Speed button
                FilledTonalButton(
                    onClick = onOpenSpeedPicker,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.width(88.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = "Speed",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = String.format("%.2gx", playbackState.speed),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
