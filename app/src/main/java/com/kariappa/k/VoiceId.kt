package com.kariappa.k

import org.json.JSONObject
import kotlin.math.sqrt

/**
 * Voice fingerprint helpers. Vosk's speaker model turns each "Hey K" into a
 * 128-number "x-vector". Same person → vectors point the same way (high cosine
 * similarity); different person → lower similarity.
 */
object VoiceId {

    /** Phrases accepted as the wake word (same as the detector grammar). */
    val WAKE = Regex("""\b(?:hey|hi|okay|ok)\s+(?:kay|k|key|kaye|cay|kei)\b""")

    /** Pulls the speaker vector out of a Vosk result JSON, if present. */
    fun speakerVector(json: String?): FloatArray? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val arr = JSONObject(json).optJSONArray("spk") ?: return null
            FloatArray(arr.length()) { arr.optDouble(it).toFloat() }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun text(json: String?): String =
        runCatching { JSONObject(json ?: "").optString("text") }.getOrDefault("")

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
