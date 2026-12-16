package com.kariappa.k

import org.json.JSONObject

/** Wake-word helpers shared by the listener and the "Test Hey K" screen. */
object VoiceId {

    /** Ways the offline detector may write "Hey K" / "Hi K". */
    val WAKE = Regex("""\b(?:hey|hi|okay|ok)\s+(?:k|kay|key|kaye|cay|kei|okay|ok)\b""")

    fun text(json: String?, key: String = "text"): String =
        runCatching { JSONObject(json ?: "").optString(key) }.getOrDefault("")
}
