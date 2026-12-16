package com.kariappa.k

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** K's voice. `say(text) { ... }` runs the block when K finishes speaking. */
class Speaker(context: Context) : TextToSpeech.OnInitListener {
    private val main = Handler(Looper.getMainLooper())
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var failed = false
    private var queued: Pair<String, (() -> Unit)?>? = null
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            failed = true
            queued?.second?.let { cb -> main.post { cb() } }
            queued = null
            return
        }
        val r = tts.setLanguage(Locale("en", "IN"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.US)
        tts.setSpeechRate(1.05f)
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
    }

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

    fun shutdown() {
        stop()
        tts.shutdown()
    }
}
