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
