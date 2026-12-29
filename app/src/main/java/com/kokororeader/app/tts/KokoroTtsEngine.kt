package com.kokororeader.app.tts

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

data class SynthesizedAudio(
    val samples: FloatArray,
    val sampleRate: Int
)

class KokoroTtsEngine(context: Context) {
    val voiceFiles = VoiceFiles(context.applicationContext)
    private val initMutex = Mutex()
    private val synthesisMutex = Mutex()

    @Volatile
    private var tts: OfflineTts? = null

    val sampleRate: Int
        get() = tts?.sampleRate() ?: 24000

    suspend fun ensureInitialized(
        onProgress: (Float, String) -> Unit
    ) {
        if (tts != null) {
            onProgress(1f, "Voices ready")
            return
        }

        initMutex.withLock {
            if (tts != null) {
                onProgress(1f, "Voices ready")
                return
            }

            onProgress(0.3f, "Getting the voices ready")
            val dir = voiceFiles.unpackBundled()
            onProgress(0.7f, "Getting the voices ready")

            withContext(Dispatchers.IO) {
                val kokoroConfig = OfflineTtsKokoroModelConfig(
                    model = "${dir.absolutePath}/model.onnx",
                    voices = "${dir.absolutePath}/voices.bin",
                    tokens = "${dir.absolutePath}/tokens.txt",
                    dataDir = "${dir.absolutePath}/espeak-ng-data",
                    lexicon = "${dir.absolutePath}/lexicon-us-en.txt",
                    lang = "en",
                    lengthScale = 1.0f
                )

                val modelConfig = OfflineTtsModelConfig(
                    kokoro = kokoroConfig,
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                    debug = false,
                    provider = "cpu"
                )

                val config = OfflineTtsConfig(
                    model = modelConfig,
                    maxNumSentences = 1,
                    silenceScale = 0.2f
                )

                val instance = OfflineTts(assetManager = null, config = config)
                Log.i(TAG, "Kokoro-82M initialized: sampleRate=${instance.sampleRate()}, speakers=${instance.numSpeakers()}")
                tts = instance
            }
            onProgress(1f, "Voices ready")
        }
    }

    suspend fun synthesize(
        text: String,
        voiceId: Int,
        speed: Float,
        cancelled: AtomicBoolean
    ): SynthesizedAudio? = withContext(Dispatchers.Default) {
        val cleanText = sanitizeForKokoro(text)
        if (cleanText.isBlank() || cancelled.get()) return@withContext null

        synthesisMutex.withLock {
            if (cancelled.get()) return@withLock null
            val engine = tts ?: return@withLock null

            val safeSid = voiceId.coerceIn(0, (engine.numSpeakers() - 1).coerceAtLeast(0))
            val safeSpeed = speed.coerceIn(0.5f, 2.2f)

            val generated = engine.generate(
                text = cleanText,
                sid = safeSid,
                speed = safeSpeed
            )

            if (cancelled.get() || generated.samples.isEmpty()) {
                null
            } else {
                val cleaned = cleanSamples(generated.samples, generated.sampleRate)
                Log.d(TAG, "Synthesized ${cleaned.size} samples @ ${generated.sampleRate}Hz for sid=$safeSid")
                SynthesizedAudio(
                    samples = cleaned,
                    sampleRate = generated.sampleRate
                )
            }
        }
    }

    private fun cleanSamples(samples: FloatArray, sampleRate: Int): FloatArray {
        val out = FloatArray(samples.size)
        val fadeSamples = (sampleRate * 0.005f).toInt().coerceAtMost(samples.size / 4)
        for (i in samples.indices) {
            val raw = samples[i]
            var v = if (raw.isFinite()) raw.coerceIn(-0.98f, 0.98f) else 0f
            if (fadeSamples > 0) {
                if (i < fadeSamples) {
                    v *= (i.toFloat() / fadeSamples)
                } else if (i >= samples.size - fadeSamples) {
                    v *= ((samples.size - 1 - i).toFloat() / fadeSamples)
                }
            }
            out[i] = v
        }
        return out
    }

    private fun sanitizeForKokoro(raw: String): String {
        // Kokoro-82M has native learned tokens for — (9), … (10), “ (14), ” (15), ; : , . ! ? ( )
        return raw
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace("--", "\u2014")
            .replace('\u2013', '\u2014')
            .replace("...", "\u2026")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun release() {
        tts?.release()
        tts = null
    }

    companion object {
        private const val TAG = "KokoroTtsEngine"
    }
}
