package com.kokororeader.app.tts

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection

class VoicesMissingException : Exception("Get the voices first.")

/**
 * The narrator voices. The two big files are too large to ship inside the app, so they are
 * downloaded once from the official Kokoro release and checked against known fingerprints.
 * The small files come with the app.
 */
class VoiceFiles(private val context: Context) {

    private data class Remote(val name: String, val size: Long, val sha256: String)

    /** Never copied to a cloud backup: it is large and can always be downloaded again. */
    val dir: File get() = File(context.noBackupFilesDir, "voices")

    private val oldDir: File get() = File(context.filesDir, "kokoro_v1_0")

    fun isDownloaded(): Boolean = REMOTE.all { isVerified(it) }

    /** Voices unpacked by versions before 1.0.0 are the same files, so reuse them. */
    suspend fun adoptOldVoices() = withContext(Dispatchers.IO) {
        if (!oldDir.exists()) return@withContext
        if (!isDownloaded()) {
            dir.mkdirs()
            for (file in REMOTE) {
                val old = File(oldDir, file.name)
                if (!isVerified(file) && old.length() == file.size && sha256(old) == file.sha256) {
                    if (old.renameTo(File(dir, file.name))) markVerified(file)
                }
            }
        }
        oldDir.deleteRecursively()
        Unit
    }

    suspend fun download(onProgress: (done: Long, total: Long) -> Unit) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val needed = REMOTE.filterNot { isVerified(it) }.sumOf { it.size - part(it).length() }
        if (dir.usableSpace < needed + SPARE_BYTES) {
            throw IOException("Not enough free space. Free up about ${(needed + SPARE_BYTES) / 1_000_000} MB and try again.")
        }
        var before = 0L
        for (file in REMOTE) {
            if (!isVerified(file)) {
                fetchWithRetries(file) { onProgress(before + it, TOTAL_BYTES) }
            }
            before += file.size
            onProgress(before, TOTAL_BYTES)
        }
    }

    private suspend fun fetchWithRetries(file: Remote, onBytes: (Long) -> Unit) {
        var failures = 0
        while (true) {
            val startedAt = part(file).length()
            try {
                fetch(file, onBytes)
                return
            } catch (e: DamagedFileException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Voice download interrupted: ${e.javaClass.simpleName}")
                failures = if (part(file).length() > startedAt) 1 else failures + 1
                if (failures >= MAX_FAILURES) {
                    throw IOException("The download stopped. Check your connection, then try again. It picks up where it left off.", e)
                }
                delay(1500L * failures)
            }
        }
    }

    private suspend fun fetch(file: Remote, onBytes: (Long) -> Unit) {
        val part = part(file)
        if (part.length() > file.size) part.delete()
        if (part.length() < file.size) {
            val connection = URL("$BASE_URL${file.name}").openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", "SpeakerBook")
                if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
                val code = connection.responseCode
                if (connection.url.protocol != "https") throw IOException("Unsafe address")
                val append = code == HttpURLConnection.HTTP_PARTIAL
                if (code != HttpURLConnection.HTTP_OK && !append) {
                    if (code == 416) part.delete()
                    throw IOException("The voice site answered with code $code")
                }
                var size = if (append) part.length() else 0L
                connection.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            size += count
                            if (size > file.size) {
                                part.delete()
                                throw DamagedFileException()
                            }
                            output.write(buffer, 0, count)
                            onBytes(size)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        if (part.length() < file.size) throw IOException("Incomplete download")
        if (sha256(part) != file.sha256) {
            part.delete()
            throw DamagedFileException()
        }
        val finished = File(dir, file.name)
        finished.delete()
        if (!part.renameTo(finished)) throw IOException("Could not save the voices")
        markVerified(file)
    }

    /** Puts the small bundled files next to the voices. */
    suspend fun unpackBundled(): File = withContext(Dispatchers.IO) {
        if (!isDownloaded()) throw VoicesMissingException()
        val marker = File(dir, "bundled.ok")
        if (!marker.exists()) {
            for (name in listOf("tokens.txt", "lexicon-us-en.txt")) {
                context.assets.open("kokoro/$name").use { input ->
                    FileOutputStream(File(dir, name)).use { input.copyTo(it) }
                }
            }
            val target = File(dir, "espeak-ng-data")
            target.deleteRecursively()
            target.mkdirs()
            unzipAsset("kokoro/espeak-ng-data.zip", target)
            marker.writeText("1")
        }
        dir
    }

    private fun unzipAsset(assetPath: String, destDir: File) {
        val safeRoot = destDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(context.assets.open(assetPath))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = File(destDir, entry.name)
                if (!out.canonicalPath.startsWith(safeRoot)) throw SecurityException("Unsafe zip entry")
                if (entry.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { zip.copyTo(it) }
                }
            }
        }
    }

    private fun part(file: Remote) = File(dir, "${file.name}.part")

    private fun marker(file: Remote) = File(dir, "${file.name}.ok")

    private fun markVerified(file: Remote) = marker(file).writeText(file.sha256)

    private fun isVerified(file: Remote): Boolean =
        File(dir, file.name).length() == file.size &&
            marker(file).let { it.exists() && it.readText() == file.sha256 }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class DamagedFileException :
        IOException("The voices didn't match the official ones, so they were thrown away. Please try again.")

    companion object {
        private const val TAG = "VoiceFiles"
        private const val MAX_FAILURES = 5
        private const val SPARE_BYTES = 60_000_000L

        // One exact version of https://huggingface.co/csukuangfj/kokoro-multi-lang-v1_0 (Apache-2.0)
        private const val BASE_URL =
            "https://huggingface.co/csukuangfj/kokoro-multi-lang-v1_0/resolve/8da34122463e59320677a45b8b86ff182ba07c82/"

        private val REMOTE = listOf(
            Remote("voices.bin", 28_200_960L, "1c5a5b983d3d50d8586d437a51f3faa2da7919ce76a013c081e65671a3447c29"),
            Remote("model.onnx", 325_560_556L, "b40f62b166ac8164b0627ef48a0b358eda0985e272fb03ef5252e7206305da11")
        )

        val TOTAL_BYTES: Long = REMOTE.sumOf { it.size }
    }
}
