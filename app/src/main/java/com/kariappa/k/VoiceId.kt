package com.kariappa.k

import org.json.JSONObject
import kotlin.math.sqrt

/**
 * Wake-word and voice-fingerprint helpers. Vosk's speaker model turns each
 * "Hey K" into a 128-number voice fingerprint ("x-vector"). Same person →
 * fingerprints point the same way (high similarity); someone else → lower.
 */
object VoiceId {

    /** Ways the offline detector may write "Hey K" / "Hi K". */
    val WAKE = Regex("""\b(?:hey|hi|okay|ok)\s+(?:k|kay|key|kaye|cay|kei|okay|ok)\b""")

    fun text(json: String?, key: String = "text"): String =
        runCatching { JSONObject(json ?: "").optString(key) }.getOrDefault("")

    /** The voice fingerprint inside a Vosk result, if present. */
    fun vector(json: String?): FloatArray? = runCatching {
        val arr = JSONObject(json ?: "").optJSONArray("spk") ?: return null
        FloatArray(arr.length()) { arr.optDouble(it).toFloat() }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun normalize(v: FloatArray): FloatArray {
        val n = sqrt(v.fold(0f) { s, x -> s + x * x }).takeIf { it > 0f } ?: return v
        return FloatArray(v.size) { v[it] / n }
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f; var na = 0f; var nb = 0f
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        return if (na == 0f || nb == 0f) 0f else dot / (sqrt(na) * sqrt(nb))
    }

    /** Average of normalized samples = your voice profile. */
    fun average(samples: List<FloatArray>): FloatArray {
        val dim = samples.first().size
        val sum = FloatArray(dim)
        samples.map(::normalize).forEach { v -> for (i in 0 until dim) sum[i] += v[i] }
        return normalize(sum)
    }

    fun encode(v: FloatArray) = v.joinToString(",")
    fun decode(s: String): FloatArray? = runCatching {
        s.split(",").map { it.toFloat() }.toFloatArray()
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}

/**
 * Takes a voice fingerprint from a short recording, and compares it with your samples.
 * Training and real use go through exactly the same steps, so the scores are comparable.
 */
object VoicePrint {
    private val lock = Any()
    const val WINDOW_MS = 1800      // fingerprint the last 1.8 s ("Hey K" plus a little around it)
    const val CAPTURE_DELAY_MS = 400L // wait this long after "Hey K" is detected, so the whole word is in

    /** Fingerprint of [audio], or null if there wasn't enough voice in it. Call from a background thread. */
    fun fingerprint(ctx: android.content.Context, audio: ShortArray): FloatArray? = synchronized(lock) {
        if (audio.size < 16000 / 2) return null
        val model = VoskHolder.get(ctx)
        val spk = VoskHolder.speaker(ctx) ?: return null
        val rec = org.vosk.Recognizer(model, 16000f, WakeWordService.GRAMMAR)
        try {
            rec.setSpeakerModel(spk)
            // The recogniser may split the window into pieces; keep the piece with the most voice.
            var best: FloatArray? = null
            var bestFrames = 0
            fun consider(json: String?) {
                val v = VoiceId.vector(json) ?: return
                val frames = runCatching { org.json.JSONObject(json ?: "").optInt("spk_frames", 1) }.getOrDefault(1)
                if (frames >= bestFrames) { best = v; bestFrames = frames }
            }
            var i = 0
            while (i < audio.size) {
                val n = minOf(1600, audio.size - i)
                val chunk = audio.copyOfRange(i, i + n)
                if (rec.acceptWaveForm(chunk, n)) consider(rec.result)
                i += n
            }
            consider(rec.finalResult)
            best
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { rec.close() }
        }
    }

    /** How much [v] sounds like you: the best of (average of your 2 closest samples, match with your average). */
    fun score(v: FloatArray, samples: List<FloatArray>): Float {
        if (samples.isEmpty()) return 0f
        val sims = samples.map { VoiceId.cosine(v, it) }.sortedDescending()
        val top = sims.take(2).average().toFloat()
        val mean = VoiceId.cosine(v, VoiceId.average(samples))
        return maxOf(top, mean)
    }

    /** After a confident match, remember this sample too, so K adapts to your voice over time. */
    fun learn(prefs: KPrefs, v: FloatArray, score: Float) {
        if (score < prefs.voiceThreshold + 0.05f) return
        val all = prefs.voiceSamples
        val base = all.take(prefs.voiceBaseCount)
        val learned = (all.drop(prefs.voiceBaseCount) + listOf(v)).takeLast(8)
        prefs.voiceSamples = base + learned
    }
}
