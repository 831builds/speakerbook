package com.kokororeader.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.kokororeader.app.playback.EngineStatus
import com.kokororeader.app.ui.library.LibraryScreen
import com.kokororeader.app.ui.library.PasteTextDialog
import com.kokororeader.app.ui.reader.ReaderScreen
import com.kokororeader.app.ui.theme.KokoroReaderTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var app: KokoroReaderApp

    private val isImportingState = mutableStateOf(false)
    private val statusBannerState = mutableStateOf<String?>(null)
    private val activeScreenBookId = mutableStateOf<Long?>(null)
    private val showPasteDialogState = mutableStateOf(false)
    private val sharedTextState = mutableStateOf("")

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* playback still works even if user declines notifications */ }

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data ?: return@registerForActivityResult
        importSelectedFile(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app = application as KokoroReaderApp

        handleIncomingShareIntent(intent)

        lifecycleScope.launch {
            app.repository.refreshBooks()
        }

        requestNotificationPermissionIfNeeded()

        setContent {
            KokoroReaderTheme {
                val books by app.repository.books.collectAsState()
                val playbackState by app.playbackController.state.collectAsState()
                val currentScreenBookId by activeScreenBookId
                val isImporting by isImportingState
                val statusBanner by statusBannerState
                val showPasteDialog by showPasteDialogState
                val sharedText by sharedTextState
                val scope = rememberCoroutineScope()

                var fontSizeSp by remember { mutableFloatStateOf(app.repository.fontSizeSp) }

                LaunchedEffect(Unit) {
                    app.repository.refreshBooks()
                }

                val downloading = playbackState.engineStatus is EngineStatus.Downloading
                LaunchedEffect(downloading) {
                    // Phones cut off downloads once the screen sleeps
                    if (downloading) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                if (currentScreenBookId != null) {
                    BackHandler {
                        activeScreenBookId.value = null
                    }

                    ReaderScreen(
                        playbackState = playbackState,
                        fontSizeSp = fontSizeSp,
                        onDownloadVoices = { app.playbackController.downloadVoices() },
                        onCancelDownload = { app.playbackController.cancelDownload() },
                        onBack = { activeScreenBookId.value = null },
                        onParagraphTapped = { paragraphIndex ->
                            app.playbackController.jumpToParagraph(paragraphIndex, startReading = true)
                        },
                        onSeekToSegment = { segmentIndex ->
                            app.playbackController.jumpToSegment(segmentIndex, startReading = true)
                        },
                        onTogglePlayPause = {
                            app.playbackController.togglePlayPause()
                        },
                        onPreviousSentence = {
                            app.playbackController.previousSentence()
                        },
                        onNextSentence = {
                            app.playbackController.nextSentence()
                        },
                        onSelectVoice = { voiceId ->
                            app.playbackController.setVoice(voiceId)
                        },
                        onPreviewVoice = { voiceId ->
                            app.playbackController.previewVoice(voiceId)
                        },
                        onStopPreview = {
                            app.playbackController.stopPreview()
                        },
                        onSelectSpeed = { speed ->
                            app.playbackController.setSpeed(speed)
                        },
                        onChangeFontSize = { newSize ->
                            fontSizeSp = newSize
                            app.repository.saveFontSizeSp(newSize)
                        }
                    )
                } else {
                    LibraryScreen(
                        books = books,
                        playbackState = playbackState,
                        isImporting = isImporting,
                        statusBanner = statusBanner,
                        onDownloadVoices = { app.playbackController.downloadVoices() },
                        onCancelDownload = { app.playbackController.cancelDownload() },
                        onImportFileClick = { launchDownloadsFilePicker() },
                        onPasteTextClick = {
                            sharedTextState.value = ""
                            showPasteDialogState.value = true
                        },
                        onOpenBook = { bookId, autoPlay ->
                            scope.launch {
                                app.playbackController.openBook(bookId, autoPlay = autoPlay)
                                activeScreenBookId.value = bookId
                            }
                        },
                        onDeleteBook = { bookId ->
                            scope.launch {
                                app.playbackController.onBookDeleted(bookId)
                                app.repository.deleteBook(bookId)
                            }
                        },
                        onToggleMiniPlayPause = {
                            app.playbackController.togglePlayPause()
                        },
                        onDismissBanner = {
                            statusBannerState.value = null
                        }
                    )
                }

                if (showPasteDialog) {
                    PasteTextDialog(
                        initialText = sharedText,
                        onDismiss = {
                            showPasteDialogState.value = false
                            sharedTextState.value = ""
                        },
                        onSave = { title, body ->
                            showPasteDialogState.value = false
                            sharedTextState.value = ""
                            importPastedText(title, body)
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        // Always persist exact reading spot if user backgrounds or closes app
        app.playbackController.persistCurrentSpot()
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                sharedTextState.value = text
                showPasteDialogState.value = true
            }
        }
    }

    /**
     * Opens the system file picker pre-navigated to the phone's Downloads folder by default.
     */
    private fun launchDownloadsFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // Use */* so .epub files with generic MIME types in Downloads are never greyed out
            type = "*/*"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val downloadsUri = Uri.parse(
                    "content://com.android.externalstorage.documents/document/primary%3ADownload"
                )
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, downloadsUri)
            }
        }
        openDocumentLauncher.launch(intent)
    }

    private fun importSelectedFile(uri: Uri) {
        isImportingState.value = true
        statusBannerState.value = null
        lifecycleScope.launch {
            try {
                val bookId = app.importer.importFromUri(uri)
                app.playbackController.openBook(bookId, autoPlay = false)
                activeScreenBookId.value = bookId
            } catch (e: Exception) {
                statusBannerState.value = e.message ?: "Could not import this file. Please pick an EPUB or TXT file."
            } finally {
                isImportingState.value = false
            }
        }
    }

    private fun importPastedText(title: String, body: String) {
        isImportingState.value = true
        statusBannerState.value = null
        lifecycleScope.launch {
            try {
                val bookId = app.importer.importPastedText(title, body)
                app.playbackController.openBook(bookId, autoPlay = false)
                activeScreenBookId.value = bookId
            } catch (e: Exception) {
                statusBannerState.value = e.message ?: "Could not save pasted text."
            } finally {
                isImportingState.value = false
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
