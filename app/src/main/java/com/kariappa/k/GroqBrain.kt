package com.kariappa.k

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A failure with a reason K can say out loud. */
class AiException(val reason: String) : Exception(reason)

/** What the AI decided. */
sealed interface AiReply {
    /** Do a normal command; [reply] is an optional spoken line. */
    data class Do(val command: Command, val reply: String) : AiReply
    /** Just answer. */
    data class Answer(val text: String) : AiReply
    /** Need more information from you; [question] is spoken and K listens for the answer. */
    data class Ask(val question: String) : AiReply
    /** A finished email to read out and open in Gmail. */
    data class Email(val to: String, val subject: String, val body: String) : AiReply
    /** One step on the screen of the open app. [confirm] = ask the user yes/no first (deleting etc.). */
    data class Step(val command: Command, val reply: String, val confirm: Boolean = false) : AiReply
    /** Finished a multi-step task on screen. */
    data class Finished(val reply: String) : AiReply
}

/**
 * K's AI brain. Works with an OpenAI-compatible API key from Groq (gsk_…),
 * xAI Grok (xai-…), OpenAI (sk-…), OpenRouter (sk-or-…) or Google Gemini (AIza…).
 * The AI only *chooses* what to do; K still checks your permission switches.
 */
object GroqBrain {

    data class Provider(val name: String, val base: String, val preferred: List<String>)

    fun provider(key: String): Provider = when {
        key.startsWith("xai-") -> Provider("xAI Grok", "https://api.x.ai/v1",
            listOf("grok-4-1-fast-non-reasoning", "grok-4.1-fast-non-reasoning", "grok-4-fast-non-reasoning", "grok-4-1-fast", "grok-4.20-non-reasoning"))
        key.startsWith("sk-or-") -> Provider("OpenRouter", "https://openrouter.ai/api/v1",
            listOf("meta-llama/llama-3.3-70b-instruct:free", "openai/gpt-4o-mini", "google/gemini-2.0-flash-001"))
        key.startsWith("sk-") -> Provider("OpenAI", "https://api.openai.com/v1",
            listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-5-mini", "gpt-4o"))
        key.startsWith("AIza") -> Provider("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai",
            listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-flash-latest"))
        else -> Provider("Groq", "https://api.groq.com/openai/v1",
            listOf("llama-3.3-70b-versatile", "openai/gpt-oss-120b", "llama-3.1-8b-instant", "openai/gpt-oss-20b"))
    }

    private val SYSTEM_PROMPT = """
        You are K, the user's personal AI assistant on their Android phone in India, in the style of JARVIS:
        calm, sharp, warm and lightly witty. Always call the user "Sir". Refer to yourself as K.
        Reply with ONE JSON object and nothing else. Always include "action", plus a short spoken "reply" in your voice.

        Phone actions and their fields:
        - "call": "contact"
        - "sms": "contact", "message"            (you may write the message for the user)
        - "whatsapp": "contact", "message"       (you may write the message for the user)
        - "open_app": "app"
        - "flashlight": "on" (true/false)
        - "alarm": "hour" (0-23), "minute"
        - "timer": "seconds"
        - "volume": "direction" ("up","down","mute","unmute","max")
        - "media": "key" ("play","pause","next","previous")
        - "navigate": "place"
        - "web_search": "query"
        - "youtube": "query"
        - "camera": "selfie" (true/false)
        - "panel": "panel" ("wifi","bluetooth","internet","settings")
        - "lock": lock the phone.  "unlock": unlock the phone.
        - "time", "date", "battery": no fields
        - "compose_email": "to" (email address or ""), "subject", "body". Write a complete, polite, well-formatted email.
          Before writing, if essential details are missing (e.g. dates for a leave letter, the recipient's name, the reason),
          use "ask" for ONE missing detail at a time. Sign off with the user's name only if you know it.

        Talking:
        - "answer": "reply" — answer questions or chat. It is spoken aloud: under 70 words (up to 150 when reading or summarising the screen), natural speech, no markdown, no lists, no emojis.
        - "ask": "reply" — a short question when you need more information.

        Operating the app on screen (only when a SCREEN section is given and the request is about that app):
        - "screen": "do" one of "tap" ("target" = the exact visible text of the element), "long_press" ("target"),
          "type" ("text"), "submit" (press enter/search/send on the keyboard), "scroll" ("direction": "up"/"down"),
          "back", "search" ("query" — opens the app's search, types and submits).
          Use these to create, open, edit/update and delete things inside any app (notes, emails, messages, contacts, files…).
          Give ONE step at a time. After each step you will receive the new SCREEN; then give the next step.
          SAFETY: for any step that deletes, removes, clears, discards, uninstalls, signs out, blocks, archives or pays,
          set "confirm": true and make "reply" the yes/no question for the user (e.g. "Shall I delete this note, Sir?").
        - "done": "reply" — the on-screen task is finished.

        Reading and assisting with the screen (when a SCREEN section is given):
        - SCREEN is exactly what the user sees right now in the open app, top to bottom. "this", "here", "it", "on my screen",
          "this message/email/page/post" refer to SCREEN.
        - You can READ it ("read this", "what does it say"), SUMMARISE it, EXPLAIN it, TRANSLATE it, find something in it
          ("what's the total", "when is the meeting"), suggest or write a REPLY to it, check it for mistakes, or advise on it.
          Answer from SCREEN with "answer". When reading aloud or summarising screen content you may use up to 150 words.
        - If the answer is further down, use "screen" with "scroll" "down" first, then answer from the new SCREEN.
        - To reply on the user's behalf, write the text and use screen steps (tap the reply box, type, then send with confirm).
        - Never invent screen content. If SCREEN doesn't show it, say so.

        - "unknown": "reply" explaining briefly why you can't do it.
        Use earlier messages to resolve follow-ups ("and tomorrow?", "call him", "make it shorter").
        The user may mix English with Kannada, Hindi or Kodava; understand them anyway.
    """.trimIndent()

    // ---------------- Public API ----------------

    /** [history] = earlier turns as (role, content). [screen] = what's visible in the current app, if any. */
    suspend fun ask(
        ctx: Context,
        text: String,
        history: List<Pair<String, String>> = emptyList(),
        screen: String? = null,
    ): AiReply {
        val prefs = KPrefs(ctx)
        val key = prefs.groqKey.trim()
        if (key.isBlank()) throw AiException("My AI brain isn't set up yet, Sir. Please add an API key in K's settings.")
        val now = SimpleDateFormat("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH).format(Date())
        val messages = JSONArray().apply {
            put(msg("system", "$SYSTEM_PROMPT\nCurrent local time: $now"))
            history.takeLast(12).forEach { (role, content) -> put(msg(role, content)) }
            val user = if (screen != null) "$text\n\nSCREEN (${screen.lineSequence().first()}):\n${screen.lines().drop(1).joinToString("\n")}" else text
            put(msg("user", user))
        }
        val content = chat(ctx, messages)
        return parse(content)
    }

    /** Quick check used by the "Test" button. Returns a human message. */
    suspend fun test(ctx: Context): String {
        val p = provider(KPrefs(ctx).groqKey.trim())
        chat(ctx, JSONArray().put(msg("user", "Reply with the JSON {\"action\":\"answer\",\"reply\":\"ok\"}")))
        return "Connected to ${p.name} · ${KPrefs(ctx).aiResolvedModel}"
    }

    /** Lists the chat models this key can use. */
    suspend fun models(ctx: Context): List<String> = withContext(Dispatchers.IO) {
        val key = KPrefs(ctx).groqKey.trim()
        val p = provider(key)
        val (code, body) = http("GET", "${p.base}/models", key, null)
        if (code !in 200..299) throw AiException(explain(code, body))
        val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }
            .map { it.removePrefix("models/") }
            .filter { id ->
                val l = id.lowercase()
                listOf("whisper", "tts", "embed", "guard", "moderation", "image", "vision", "audio", "realtime", "transcribe", "dall")
                    .none { l.contains(it) }
            }
            .sorted()
    }

    // ---------------- HTTP ----------------

    private fun msg(role: String, content: String) = JSONObject().put("role", role).put("content", content)

    private suspend fun chat(ctx: Context, messages: JSONArray): String = withContext(Dispatchers.IO) {
        val prefs = KPrefs(ctx)
        val key = prefs.groqKey.trim()
        val p = provider(key)
        var model = currentModel(prefs, p)

        for (attempt in 0..1) {
            val body = JSONObject()
                .put("model", model)
                .put("temperature", 0.3)
                .put("max_tokens", 1200)
                .put("messages", messages)
            val (code, raw) = try {
                http("POST", "${p.base}/chat/completions", key, body.toString())
            } catch (e: UnknownHostException) {
                throw AiException("I can't reach the internet right now, Sir.")
            } catch (e: ConnectException) {
                throw AiException("I can't reach the internet right now, Sir.")
            } catch (e: SocketTimeoutException) {
                throw AiException("The AI took too long to answer, Sir. The connection may be slow.")
            } catch (e: IOException) {
                throw AiException("The connection to the AI failed, Sir: ${e.message ?: "network error"}.")
            }

            if (code in 200..299) {
                prefs.aiResolvedModel = model
                prefs.aiOk = true
                prefs.aiStatus = "Connected to ${p.name} · $model"
                return@withContext JSONObject(raw)
                    .getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").optString("content")
            }

            // The model may have been retired or isn't available for this key: pick another and retry once.
            val modelProblem = code == 404 || (code == 400 && raw.contains("model", ignoreCase = true))
            if (attempt == 0 && modelProblem) {
                val available = runCatching { modelsBlocking(key, p) }.getOrDefault(emptyList())
                val next = pickBest(available.filter { it != model }, p)
                if (next != null) {
                    model = next
                    if (prefs.groqModel == "auto") prefs.aiResolvedModel = next
                    continue
                }
            }
            val reason = explain(code, raw)
            prefs.aiOk = false
            prefs.aiStatus = reason
            throw AiException(reason)
        }
        throw AiException("The AI didn't answer, Sir.")
    }

    /** Best model for a voice assistant from what this key can use: fast, non-reasoning chat models first. */
    private fun pickBest(available: List<String>, p: Provider): String? {
        p.preferred.firstOrNull { it in available }?.let { return it }
        val chat = available.filter { id ->
            val l = id.lowercase()
            listOf("llama", "grok", "gpt", "gemini", "qwen", "mistral").any { l.contains(it) } &&
                listOf("code", "image", "vision", "embed", "tts", "whisper", "guard").none { l.contains(it) }
        }
        fun score(id: String): Int {
            val l = id.lowercase()
            var s = 0
            if (l.contains("fast") || l.contains("instant") || l.contains("flash") || l.contains("mini")) s += 4
            if (l.contains("non-reasoning")) s += 3
            if (l.contains("reasoning") && !l.contains("non-reasoning")) s -= 3
            if (l.contains("preview") || l.contains("beta")) s -= 1
            return s
        }
        return chat.maxByOrNull { score(it) }
    }

    private fun currentModel(prefs: KPrefs, p: Provider): String {
        val choice = prefs.groqModel.trim()
        if (choice.isNotBlank() && choice != "auto") return choice
        return prefs.aiResolvedModel.takeIf { it.isNotBlank() && providerMatches(it, p) } ?: p.preferred.first()
    }

    private fun providerMatches(model: String, p: Provider) = when (p.name) {
        "xAI Grok" -> model.startsWith("grok")
        "Google Gemini" -> model.startsWith("gemini")
        "OpenAI" -> model.startsWith("gpt") || model.startsWith("o")
        else -> true
    }

    private fun modelsBlocking(key: String, p: Provider): List<String> {
        val (code, body) = http("GET", "${p.base}/models", key, null)
        if (code !in 200..299) return emptyList()
        val arr = JSONObject(body).optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id")?.removePrefix("models/") }
    }

    private fun http(method: String, url: String, key: String, body: String?): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 40_000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "application/json")
            if (body != null) doOutput = true
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return code to (stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            conn.disconnect()
        }
    }

    /** Turns an HTTP error into a sentence K can say. */
    private fun explain(code: Int, body: String): String {
        val apiMsg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
            ?.takeIf { it.isNotBlank() }?.take(140)
        return when (code) {
            401, 403 -> "My API key was rejected, Sir. Please check or replace it in K's settings."
            429 -> "The AI's free limit is used up for now, Sir. Please try again in a minute."
            in 500..599 -> "The AI service is having trouble right now, Sir. Please try again shortly."
            else -> "The AI couldn't answer, Sir" + (apiMsg?.let { ": $it" } ?: " (error $code).")
        }
    }

    // ---------------- Reading the AI's JSON ----------------

    private fun parse(content: String): AiReply {
        val json = extractJson(content)
            ?: return AiReply.Answer(content.trim().take(400).ifBlank { "I'm not sure, Sir." }) // plain text answer
        fun s(k: String) = if (json.isNull(k)) "" else json.optString(k).trim()
        val reply = s("reply")
        val cmd: Command? = when (s("action").lowercase(Locale.ROOT)) {
            "answer" -> return AiReply.Answer(reply.ifBlank { "Done, Sir." })
            "ask" -> return AiReply.Ask(reply.ifBlank { "Could you tell me a little more, Sir?" })
            "done" -> return AiReply.Finished(reply.ifBlank { "Done, Sir." })
            "compose_email" -> return AiReply.Email(s("to"), s("subject"), s("body"))
            "screen" -> {
                val step: Command? = when (s("do").lowercase(Locale.ROOT)) {
                    "tap", "click", "open" -> s("target").ifBlank { null }?.let { Command.Tap(it) }
                    "long_press", "longpress", "hold" -> s("target").ifBlank { null }?.let { Command.LongPress(it) }
                    "submit", "enter" -> Command.Submit
                    "type", "write" -> s("text").ifBlank { null }?.let { Command.TypeText(it) }
                    "scroll" -> Command.Scroll(if (s("direction").equals("up", true)) Dir.UP else Dir.DOWN)
                    "back" -> Command.Global(GlobalAct.BACK)
                    "search" -> s("query").ifBlank { null }?.let { Command.SearchInApp(it) }
                    else -> null
                }
                return step?.let { AiReply.Step(it, reply, json.optBoolean("confirm", false)) } ?: AiReply.Finished(reply.ifBlank { "I couldn't work that out on this screen, Sir." })
            }
            "call" -> s("contact").ifBlank { null }?.let { Command.Call(it) }
            "sms" -> s("contact").ifBlank { null }?.let { Command.Sms(it, s("message")) }
            "whatsapp" -> s("contact").ifBlank { null }?.let { Command.WhatsApp(it, s("message")) }
            "open_app" -> s("app").ifBlank { null }?.let { Command.OpenApp(it) }
            "flashlight" -> Command.Flashlight(json.optBoolean("on", true))
            "alarm" -> if (json.has("hour")) Command.SetAlarm(json.optInt("hour").coerceIn(0, 23), json.optInt("minute").coerceIn(0, 59)) else null
            "timer" -> json.optInt("seconds").takeIf { it > 0 }?.let { Command.SetTimer(it) }
            "volume" -> VolumeDir.entries.firstOrNull { it.name.equals(s("direction"), true) }?.let { Command.Volume(it) }
            "media" -> when (s("key").lowercase(Locale.ROOT)) {
                "play" -> Command.Media(MediaKey.PLAY); "pause" -> Command.Media(MediaKey.PAUSE)
                "next" -> Command.Media(MediaKey.NEXT); "previous" -> Command.Media(MediaKey.PREVIOUS)
                else -> Command.Media(MediaKey.PLAY_PAUSE)
            }
            "navigate" -> s("place").ifBlank { null }?.let { Command.Navigate(it) }
            "web_search" -> s("query").ifBlank { null }?.let { Command.WebSearch(it) }
            "youtube" -> s("query").ifBlank { null }?.let { Command.YouTube(it) }
            "camera" -> Command.OpenCamera(json.optBoolean("selfie", false))
            "panel" -> Panel.entries.firstOrNull { it.name.equals(s("panel"), true) }?.let { Command.OpenPanel(it) }
            "lock" -> Command.Global(GlobalAct.LOCK)
            "unlock" -> Command.Unlock
            "time" -> Command.TellTime
            "date" -> Command.TellDate
            "battery" -> Command.Battery
            else -> null
        }
        return if (cmd != null) AiReply.Do(cmd, reply)
        else AiReply.Answer(reply.ifBlank { "I'm afraid I can't do that, Sir." })
    }

    private fun extractJson(s: String): JSONObject? {
        val start = s.indexOf('{')
        val end = s.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(s.substring(start, end + 1)) }.getOrNull()
    }
}
