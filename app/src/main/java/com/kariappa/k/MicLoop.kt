package com.kariappa.k

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import kotlin.math.sqrt

/** Loads the offline Vosk model once and shares it (wake word, offline commands, test screen). */
object VoskHolder {
    @Volatile private var model: Model? = null

    /** Call from a background thread. */
    fun get(ctx: Context): Model =
        model ?: synchronized(this) { model ?: Model(VoskModels.path(ctx.applicationContext)).also { model = it } }

    val loaded: Boolean get() = model != null

    @Volatile private var speaker: SpeakerModel? = null

    /** Voice-fingerprint model (for Voice ID), or null if not downloaded. Call from a background thread. */
    fun speaker(ctx: Context): SpeakerModel? {
        if (!VoskModels.speakerReady(ctx)) return null
        return speaker ?: synchronized(this) {
            speaker ?: runCatching { SpeakerModel(VoskModels.speakerPath(ctx.applicationContext)) }.getOrNull()
                ?.also { speaker = it }
        }
    }
}

/**
 * Reads the microphone and feeds Vosk, with a voice boost so soft or slow
 * speech is still heard. [grammar] = only listen for these phrases (wake word);
 * null = understand any words (offline command mode).
 */
class MicLoop(
    private val model: Model,
    private val grammar: String?,
    private val boost: Float,
    private val listener: Listener,
    private val speaker: SpeakerModel? = null,
) {
    interface Listener {
        fun onPartial(text: String) {}
        fun onResult(text: String)
        /** Like [onResult], plus the speaker's voice fingerprint when Voice ID is available. */
        fun onSpeech(text: String, voice: FloatArray?) = onResult(text)
        fun onLevel(level: Float) {}
        fun onError(message: String)
        /** Android is giving K pure silence (it blocks background apps from the mic). */
        fun onSilenced() {}
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false

    // Last 3 seconds of audio, for taking a voice fingerprint of exactly what was just said.
    private val ring = ShortArray(RATE * 3)
    private var ringPos = 0
    private var ringFilled = 0
    private val ringLock = Any()

    /** The most recent [ms] milliseconds of audio. */
    fun snapshot(ms: Int): ShortArray = synchronized(ringLock) {
        val len = minOf(RATE * ms / 1000, ringFilled)
        val out = ShortArray(len)
        var p = (ringPos - len + ring.size) % ring.size
        for (i in 0 until len) {
            out[i] = ring[p]
            p = (p + 1) % ring.size
        }
        out
    }
    private var thread: Thread? = null

    val isRunning get() = running

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        thread = Thread({
            var rec: AudioRecord? = null
            var recognizer: Recognizer? = null
            try {
                val r = if (grammar != null) Recognizer(model, RATE.toFloat(), grammar) else Recognizer(model, RATE.toFloat())
                recognizer = r
                speaker?.let { r.setSpeakerModel(it) }
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val mic = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2,
                )
                rec = mic
                if (mic.state != AudioRecord.STATE_INITIALIZED) {
                    post { listener.onError("The microphone couldn't be opened. Another app may be using it.") }
                    return@Thread
                }
                // Phone's own gain control and noise suppression, where available.
                runCatching { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(mic.audioSessionId)?.enabled = true }
                runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(mic.audioSessionId)?.enabled = true }
                mic.startRecording()

                val buf = ShortArray(1600) // 100 ms
                var speechLevel = 1500.0   // running estimate of how loud your voice is
                var lastPartial = ""
                var zeroMs = 0
                var reportedSilence = false
                while (running) {
                    val n = mic.read(buf, 0, buf.size)
                    if (n <= 0) continue

                    // ---- voice boost ----
                    var sum = 0.0
                    for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                    val rms = sqrt(sum / n)
                    // A real room is never perfectly silent; exact zeros mean Android has muted K's mic.
                    if (rms < 1.0) zeroMs += 100 else zeroMs = 0
                    if (zeroMs >= 4000 && !reportedSilence) {
                        reportedSilence = true
                        post { listener.onSilenced() }
                    }
                    if (rms > 120) speechLevel = speechLevel * 0.95 + rms * 0.05
                    val gain = if (rms < 60) 1.0 // silence: don't amplify the hiss
                    else (TARGET / speechLevel).coerceIn(1.0, boost.toDouble().coerceAtLeast(1.0))
                    if (gain > 1.01) {
                        for (i in 0 until n) {
                            buf[i] = (buf[i] * gain).toInt().coerceIn(-32768, 32767).toShort()
                        }
                    }
                    synchronized(ringLock) {
                        for (i in 0 until n) {
                            ring[ringPos] = buf[i]
                            ringPos = (ringPos + 1) % ring.size
                        }
                        ringFilled = minOf(ringFilled + n, ring.size)
                    }
                    val level = ((rms * gain) / 4000.0).coerceIn(0.0, 1.0).toFloat()
                    post { listener.onLevel(level) }

                    // ---- recognise ----
                    if (r.acceptWaveForm(buf, n)) {
                        val json = r.result
                        val text = VoiceId.text(json).trim()
                        val voice = if (speaker != null) VoiceId.vector(json) else null
                        lastPartial = ""
                        if (text.isNotBlank() && text != "[unk]") post { listener.onSpeech(text, voice) }
                    } else {
                        val p = VoiceId.text(r.partialResult, "partial").trim()
                        if (p.isNotBlank() && p != lastPartial && p != "[unk]") {
                            lastPartial = p
                            post { listener.onPartial(p) }
                        }
                    }
                }
            } catch (e: Throwable) {
                post { listener.onError("${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(160)) }
            } finally {
                runCatching { rec?.stop() }
                runCatching { rec?.release() }
                runCatching { recognizer?.close() }
            }
        }, "K-mic").also { it.start() }
    }

    fun stop() {
        running = false
        runCatching { thread?.join(400) }
        thread = null
    }

    private fun post(block: () -> Unit) {
        main.post { if (running) block() }
    }

    companion object {
        private const val RATE = 16000
        private const val TARGET = 3000.0
    }
}
