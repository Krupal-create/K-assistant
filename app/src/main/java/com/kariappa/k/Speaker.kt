package com.kariappa.k

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * K's voice. Picks a calm British male voice (Jarvis-style) unless you chose
 * another in settings. `say(text) { ... }` runs the block when K finishes.
 */
class Speaker private constructor(context: Context) : TextToSpeech.OnInitListener {

    companion object {
        @Volatile private var instance: Speaker? = null

        /** One voice engine for the whole app, started once and kept warm. */
        fun shared(context: Context): Speaker =
            instance ?: synchronized(this) { instance ?: Speaker(context.applicationContext).also { instance = it } }
    }

    private val readyListeners = mutableListOf<() -> Unit>()

    /** Runs [cb] once the voice engine is ready (immediately if it already is). */
    fun whenReady(cb: () -> Unit) {
        if (ready) main.post { cb() } else readyListeners += cb
    }

    private val prefs = KPrefs(context)
    private val main = Handler(Looper.getMainLooper())
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var failed = false
    private var queued: Pair<String, (() -> Unit)?>? = null
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()
    private val appCtx = context.applicationContext
    private val gen = AtomicInteger(0)
    private var player: MediaPlayer? = null

    /** Why the last Grok voice attempt fell back to the phone voice ("" = it worked). */
    @Volatile var lastGrokError: String = ""
        private set

    /** True while K is talking (drives the character face's mouth). */
    var speaking by mutableStateOf(false)
        private set

    /** Voice-name prefixes that sound most like Jarvis on Google's TTS engine, best first. */
    private val jarvisLike = listOf(
        "en-gb-x-rjs", "en-gb-x-gbd", "en-gb-x-gbb",
        "en-us-x-iom", "en-us-x-iol", "en-us-x-tpd",
        "en-in-x-ene", "en-in-x-end", "en-au-x-aud",
    )

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            failed = true
            queued?.second?.let { cb -> main.post { cb() } }
            queued = null
            return
        }
        applyVoice(prefs.voiceName)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { main.post { speaking = true } }
            override fun onDone(utteranceId: String?) = fire(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = fire(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = fire(utteranceId)
        })
        ready = true
        queued?.let { (text, cb) -> say(text, cb) }
        queued = null
        readyListeners.forEach { cb -> main.post { cb() } }
        readyListeners.clear()
    }

    /** English voices installed on this phone, best Jarvis-like ones first. */
    fun englishVoices(): List<Voice> {
        if (!ready) return emptyList()
        val all = runCatching { tts.voices }.getOrNull().orEmpty()
            .filter { it.locale.language == "en" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
        return all.sortedWith(compareBy<Voice>(
            { v -> jarvisLike.indexOfFirst { v.name.startsWith(it) }.let { if (it < 0) 99 else it } },
            { v -> if (v.isNetworkConnectionRequired) 1 else 0 },
            { it.name },
        ))
    }

    /** Use [name], or auto-pick the most Jarvis-like voice if blank/missing. */
    fun applyVoice(name: String) {
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
        val chosen = voices.firstOrNull { it.name == name }
            ?: jarvisLike.firstNotNullOfOrNull { prefix ->
                voices.filter { it.name.startsWith(prefix) }.minByOrNull { if (it.isNetworkConnectionRequired) 1 else 0 }
            }
        if (chosen != null) {
            tts.voice = chosen
        } else {
            val r = tts.setLanguage(Locale.UK)
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.US)
        }
        applyStyle()
    }

    /** Pitch and pace for K's character (Jarvis, Friday, Butler, Natural). */
    fun applyStyle() {
        val st = VoiceStyle.of(prefs.voiceStyle)
        tts.setPitch(st.pitch)
        tts.setSpeechRate(st.rate)
    }

    fun currentVoiceName(): String = runCatching { tts.voice?.name }.getOrNull().orEmpty()

    private fun fire(id: String?) {
        main.post { speaking = false }
        val cb = id?.let { callbacks.remove(it) } ?: return
        main.post { cb() }
    }

    fun say(text: String, then: (() -> Unit)? = null) {
        val grok = prefs.grokVoice
        val key = prefs.xaiVoiceKey
        if (text.isNotBlank() && grok.isNotBlank() && key.isNotBlank()) {
            sayGrok(text, grok, key, then)
            return
        }
        sayPhone(text, then)
    }

    private fun sayPhone(text: String, then: (() -> Unit)?) {
        if (failed || text.isBlank()) {
            then?.let { cb -> main.post { cb() } }
            return
        }
        if (!ready) {
            queued = text to then
            return
        }
        val id = UUID.randomUUID().toString()
        if (then != null) callbacks[id] = then
        val params = Bundle().apply { putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC) }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, id) == TextToSpeech.ERROR) fire(id)
    }

    /** Stops speaking and drops any pending "when done" callbacks. */
    fun stop() {
        gen.incrementAndGet()
        releasePlayer()
        callbacks.clear()
        queued = null
        if (ready) tts.stop()
    }

    // ---------------- Grok character voices (xAI text-to-speech) ----------------

    private fun sayGrok(text: String, voice: String, key: String, then: (() -> Unit)?) {
        val my = gen.incrementAndGet()
        releasePlayer()
        if (ready) tts.stop()
        val speed = 1.0f
        Thread {
            val file = try {
                grokAudio(text, voice, key, speed).also { lastGrokError = "" }
            } catch (e: Exception) {
                lastGrokError = e.message ?: e.javaClass.simpleName
                null
            }
            main.post {
                if (my != gen.get()) return@post          // stopped or replaced meanwhile
                if (file == null) sayPhone(text, then) else play(file, my, text, then)
            }
        }.start()
    }

    private fun play(file: File, my: Int, text: String, then: (() -> Unit)?) {
        try {
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.path)
            mp.setOnCompletionListener {
                releasePlayer()
                if (my == gen.get()) then?.invoke()
            }
            mp.setOnErrorListener { _, _, _ ->
                releasePlayer()
                if (my == gen.get()) sayPhone(text, then)
                true
            }
            mp.prepare()
            mp.start()
            speaking = true
        } catch (e: Exception) {
            releasePlayer()
            lastGrokError = "Couldn't play the voice: ${e.message}"
            sayPhone(text, then)
        }
    }

    private fun releasePlayer() {
        if (player != null) main.post { speaking = false }
        player?.let { runCatching { it.stop() }; runCatching { it.release() } }
        player = null
    }

    /** Fetches (or reuses a cached copy of) the spoken audio for [text]. Repeated phrases play instantly. */
    private fun grokAudio(text: String, voice: String, key: String, speed: Float): File {
        val dir = File(appCtx.cacheDir, "k_voice").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-1")
            .digest("$voice|$speed|$text".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val out = File(dir, "$name.mp3")
        if (out.length() > 0) { out.setLastModified(System.currentTimeMillis()); return out }

        val conn = (URL("https://api.x.ai/v1/tts").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "application/json")
        }
        val body = JSONObject()
            .put("text", text.take(4000))
            .put("voice_id", voice)
            .put("language", "en")
            .put("speed", speed.toDouble())
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
            conn.disconnect()
            throw IllegalStateException(
                when (code) {
                    401, 403 -> "The xAI key was refused for voices"
                    429 -> "xAI voice limit reached, try later"
                    else -> "xAI voice error $code ${err.take(120)}"
                }
            )
        }
        val tmp = File(dir, "$name.part")
        conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        conn.disconnect()
        tmp.renameTo(out)
        // Keep the cache small: newest 80 clips.
        dir.listFiles()?.filter { it.extension == "mp3" }?.sortedByDescending { it.lastModified() }
            ?.drop(80)?.forEach { it.delete() }
        return out
    }

}

/** Friendly label for a TTS voice name like "en-gb-x-rjs-local". */
fun voiceLabel(name: String): String {
    val region = when {
        name.startsWith("en-gb") -> "British"
        name.startsWith("en-us") -> "American"
        name.startsWith("en-in") -> "Indian"
        name.startsWith("en-au") -> "Australian"
        else -> "English"
    }
    val code = name.removePrefix("en-").substringAfter("-x-", name).substringBefore("-")
    val jarvis = name.startsWith("en-gb-x-rjs") || name.startsWith("en-gb-x-gbd") || name.startsWith("en-gb-x-gbb")
    val net = if (name.contains("network")) " · online" else ""
    return "$region · $code$net" + if (jarvis) " · Jarvis-like" else ""
}

/** K's speaking character: how deep and how fast it talks. */
enum class VoiceStyle(val id: String, val title: String, val blurb: String, val pitch: Float, val rate: Float, val grokSpeed: Float) {
    JARVIS("jarvis", "Jarvis", "Calm, deep and composed", 0.86f, 0.98f, 1.0f),
    FRIDAY("friday", "Friday", "Bright, quick and lively", 1.12f, 1.08f, 1.1f),
    BUTLER("butler", "Butler", "Slow, warm and formal", 0.78f, 0.88f, 0.9f),
    NATURAL("natural", "Natural", "The voice as it is", 1.0f, 1.0f, 1.0f);

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: JARVIS
    }
}

/** Grok's character voices (need an xAI key and internet). id, name, tone. */
val GROK_VOICES = listOf(
    Triple("leo", "Leo", "British · authoritative"),
    Triple("rex", "Rex", "Confident and clear"),
    Triple("sal", "Sal", "Smooth and balanced"),
    Triple("ara", "Ara", "Warm and friendly"),
    Triple("eve", "Eve", "Energetic and upbeat"),
)
