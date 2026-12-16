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
 * Downloads the small offline speech model used only to spot "Hey K".
 * Indian-English model first (~36 MB), US-English as a backup.
 */
object VoskModels {
    private val URLS = listOf(
        "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip",
        "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
    )

    private fun root(ctx: Context) = File(ctx.filesDir, "vosk-model")
    fun isReady(ctx: Context) = File(root(ctx), ".ready").exists()
    fun path(ctx: Context): String = root(ctx).absolutePath

    /** Returns the model folder, downloading it first if needed. */
    suspend fun ensure(ctx: Context): String {
        if (!isReady(ctx)) download(ctx.applicationContext) {}
        return path(ctx)
    }

    suspend fun download(ctx: Context, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        var last: Exception? = null
        for (url in URLS) {
            try {
                fetchAndUnpack(ctx, url, onProgress)
                return@withContext
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("Download failed")
    }

    private suspend fun fetchAndUnpack(ctx: Context, url: String, onProgress: (Int) -> Unit) {
        val zip = File(ctx.cacheDir, "vosk.zip")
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
        val tmp = File(ctx.filesDir, "vosk-tmp").apply { deleteRecursively(); mkdirs() }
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

        val dest = root(ctx)
        dest.deleteRecursively()
        if (!tmp.renameTo(dest)) throw IOException("Couldn't save the model")
        File(dest, ".ready").createNewFile()
    }
}
