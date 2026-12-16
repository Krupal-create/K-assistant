package com.kariappa.k

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Downloads the two small offline models K needs:
 *  1. speech model (~36 MB) to spot "Hey K"
 *  2. speaker model (~13 MB) to check it's YOUR voice
 */
object VoskModels {
    private val SPEECH_URLS = listOf(
        "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip",
        "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
    )
    private const val SPEAKER_URL = "https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip"

    private fun speechDir(ctx: Context) = File(ctx.filesDir, "vosk-model")
    private fun speakerDir(ctx: Context) = File(ctx.filesDir, "vosk-spk")
    private fun ready(dir: File) = File(dir, ".ready").exists()

    fun isReady(ctx: Context) = ready(speechDir(ctx)) && ready(speakerDir(ctx))
    fun path(ctx: Context): String = speechDir(ctx).absolutePath
    fun speakerPath(ctx: Context): String = speakerDir(ctx).absolutePath

    /** Downloads whatever is missing. */
    suspend fun ensure(ctx: Context) {
        if (!isReady(ctx)) download(ctx.applicationContext) {}
    }

    suspend fun download(ctx: Context, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        if (!ready(speechDir(ctx))) {
            var last: Exception? = null
            var ok = false
            for (url in SPEECH_URLS) {
                try {
                    fetchAndUnpack(ctx, url, speechDir(ctx)) { onProgress(it * 75 / 100) }
                    ok = true
                    break
                } catch (e: Exception) {
                    last = e
                }
            }
            if (!ok) throw last ?: IOException("Download failed")
        }
        if (!ready(speakerDir(ctx))) {
            fetchAndUnpack(ctx, SPEAKER_URL, speakerDir(ctx)) { onProgress(75 + it * 25 / 100) }
        }
        withContext(Dispatchers.Main) { onProgress(100) }
    }

    private suspend fun fetchAndUnpack(ctx: Context, url: String, dest: File, onProgress: (Int) -> Unit) {
        val zip = File(ctx.cacheDir, "vosk-${dest.name}.zip")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                zip.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                withContext(Dispatchers.Main) { onProgress(pct) }
                            }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }

        // Unzip, dropping the top-level folder name, with a zip-slip check.
        val tmp = File(ctx.filesDir, "${dest.name}-tmp").apply { deleteRecursively(); mkdirs() }
        val tmpRoot = tmp.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val rel = entry.name.substringAfter('/', "")
                if (rel.isNotEmpty()) {
                    val f = File(tmp, rel)
                    if (!f.canonicalPath.startsWith(tmpRoot)) throw IOException("Bad zip entry: ${entry.name}")
                    if (entry.isDirectory) f.mkdirs()
                    else {
                        f.parentFile?.mkdirs()
                        f.outputStream().use { zis.copyTo(it) }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        zip.delete()

        dest.deleteRecursively()
        if (!tmp.renameTo(dest)) throw IOException("Couldn't save the model")
        File(dest, ".ready").createNewFile()
    }
}
