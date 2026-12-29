package com.kokororeader.app

import android.app.Application
import com.kokororeader.app.data.BookRepository
import com.kokororeader.app.parser.BookImporter
import com.kokororeader.app.playback.AudiobookController
import com.kokororeader.app.tts.KokoroTtsEngine

class KokoroReaderApp : Application() {

    lateinit var repository: BookRepository
        private set

    lateinit var importer: BookImporter
        private set

    lateinit var ttsEngine: KokoroTtsEngine
        private set

    lateinit var playbackController: AudiobookController
        private set

    override fun onCreate() {
        super.onCreate()
        repository = BookRepository(this)
        importer = BookImporter(this, repository)
        ttsEngine = KokoroTtsEngine(this)
        playbackController = AudiobookController(this, repository, ttsEngine)
        playbackController.warmUpEngine()
    }
}
