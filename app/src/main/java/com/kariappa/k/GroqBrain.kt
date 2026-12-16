package com.kariappa.k

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI fallback. Only used when the offline rules don't understand you AND you
 * switched "AI fallback" on. The AI only *chooses* an action; K still checks
 * your permission switches before doing anything.
 */
object GroqBrain {
    private const val ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"

    private val SYSTEM_PROMPT = """
        You are K, a personal AI assistant on the user's Android phone in India, in the style of JARVIS:
        calm, sharp, warm, lightly witty, and you address the user as "sir".
        For every message, reply with ONE JSON object and nothing else.
        Always include "action". Allowed actions and their fields:
        - "call": "contact"
        - "sms": "contact", "message"
        - "whatsapp": "contact", "message"
        - "open_app": "app"
        - "flashlight": "on" (true or false)
        - "alarm": "hour" (0-23), "minute" (0-59)
        - "timer": "seconds"
        - "volume": "direction" ("up", "down", "mute", "unmute", "max")
        - "navigate": "place"
        - "web_search": "query"
        - "youtube": "query"
        - "camera": "selfie" (true or false)
        - "panel": "panel" ("wifi", "bluetooth", "internet", "settings")
        - "time", "date", "battery": no fields
        - "answer": "reply" — for questions, advice or conversation you can answer yourself. It will be spoken aloud: under 60 words, natural spoken English, no markdown, no lists, no emojis.
        - "unknown": the request needs something K cannot do.
        Any action may also include a short spoken "reply" in your JARVIS voice (e.g. "Calling Amma now, sir.").
        Use earlier messages in the conversation to resolve follow-ups like "and tomorrow?" or "call him".
        The user may mix English with Kannada, Hindi or Kodava words; understand them anyway.
    """.trimIndent()

    /** [history] = earlier turns of this conversation, as (role, content) with role "user" or "assistant". */
    suspend fun interpret(
        apiKey: String,
        model: String,
        text: String,
        history: List<Pair<String, String>> = emptyList(),
    ): Command = withContext(Dispatchers.IO) {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH).format(Date())
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put("max_tokens", 300)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", "$SYSTEM_PROMPT\nCurrent local time: $now"))
                history.takeLast(8).forEach { (role, content) ->
                    put(JSONObject().put("role", role).put("content", content))
                }
                put(JSONObject().put("role", "user").put("content", text))
            })

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("Groq HTTP $code: ${raw.take(200)}")
            val content = JSONObject(raw)
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
            toCommand(JSONObject(content), text)
        } finally {
            conn.disconnect()
        }
    }

    private fun toCommand(o: JSONObject, original: String): Command {
        fun s(key: String) = if (o.isNull(key)) "" else o.optString(key).trim()
        val cmd: Command? = when (s("action").lowercase(Locale.ROOT)) {
            "call" -> s("contact").ifBlank { null }?.let { Command.Call(it) }
            "sms" -> s("contact").ifBlank { null }?.let { Command.Sms(it, s("message")) }
            "whatsapp" -> s("contact").ifBlank { null }?.let { Command.WhatsApp(it, s("message")) }
            "open_app" -> s("app").ifBlank { null }?.let { Command.OpenApp(it) }
            "flashlight" -> Command.Flashlight(o.optBoolean("on", true))
            "alarm" -> if (o.has("hour")) Command.SetAlarm(o.optInt("hour").coerceIn(0, 23), o.optInt("minute").coerceIn(0, 59)) else null
            "timer" -> o.optInt("seconds").takeIf { it > 0 }?.let { Command.SetTimer(it) }
            "volume" -> VolumeDir.entries.firstOrNull { it.name.equals(s("direction"), true) }?.let { Command.Volume(it) }
            "navigate" -> s("place").ifBlank { null }?.let { Command.Navigate(it) }
            "web_search" -> s("query").ifBlank { null }?.let { Command.WebSearch(it) }
            "youtube" -> s("query").ifBlank { null }?.let { Command.YouTube(it) }
            "camera" -> Command.OpenCamera(o.optBoolean("selfie", false))
            "panel" -> Panel.entries.firstOrNull { it.name.equals(s("panel"), true) }?.let { Command.OpenPanel(it) }
            "time" -> Command.TellTime
            "date" -> Command.TellDate
            "battery" -> Command.Battery
            "answer" -> s("reply").ifBlank { null }?.let { Command.Say(it) }
            else -> null
        }
        return cmd ?: Command.Unknown(original)
    }
}
