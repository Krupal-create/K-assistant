package com.kariappa.k

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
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
            override fun onStart(utteranceId: String?) {}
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
        tts.setPitch(0.9f)       // a little deeper
        tts.setSpeechRate(1.0f)
    }

    fun currentVoiceName(): String = runCatching { tts.voice?.name }.getOrNull().orEmpty()

    private fun fire(id: String?) {
        val cb = id?.let { callbacks.remove(it) } ?: return
        main.post { cb() }
    }

    fun say(text: String, then: (() -> Unit)? = null) {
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
        callbacks.clear()
        queued = null
        if (ready) tts.stop()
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
