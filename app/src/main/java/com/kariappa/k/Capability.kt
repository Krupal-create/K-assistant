package com.kariappa.k

import android.Manifest
import android.content.Context

/**
 * Everything K is able to do. You switch each one on or off in the K app,
 * and K refuses anything you have switched off — even if the AI asks for it.
 */
enum class Capability(
    val title: String,
    val example: String,
    val verb: String,
    val sensitive: Boolean = false,
    val runtimePermissions: Array<String> = emptyArray(),
) {
    CALLS("Phone calls", "“Call Amma”", "make calls", true,
        arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)),
    SMS("Send SMS", "“Message Ravi saying I'm on the way”", "send SMS", true,
        arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)),
    WHATSAPP("WhatsApp", "“WhatsApp Appa saying reached home”", "send WhatsApp messages", true,
        arrayOf(Manifest.permission.READ_CONTACTS)),
    EMAIL("Email", "“Compose a leave letter email to my manager”", "write emails"),
    OPEN_APPS("Open apps", "“Open Instagram”", "open apps"),
    SCREEN("Control apps on screen", "“Search tech”, “Tap Compose”, “Scroll down”, “Go back”", "control the screen"),
    LOCK("Lock & unlock phone", "“Lock screen”, “Unlock my phone” (needs your PIN saved)", "lock or unlock the phone"),
    FLASHLIGHT("Flashlight", "“Turn on the torch”", "use the flashlight"),
    ALARMS("Alarms & timers", "“Wake me up at 6:30 am”, “Timer for 10 minutes”", "set alarms or timers"),
    VOLUME("Volume & media", "“Volume up”, “Pause”, “Next song”", "change the volume or media"),
    NAVIGATION("Maps", "“Navigate to Madikeri”", "start navigation"),
    SEARCH("Google & YouTube", "“Search coffee prices today”, “Play lo-fi on YouTube”", "search the web"),
    CAMERA("Camera", "“Take a selfie”", "open the camera"),
    PANELS("Wi-Fi, Bluetooth & data", "“Turn on Wi-Fi” opens the quick panel", "open settings panels"),
    INFO("Time, date & battery", "“What's the time?”, “Battery level”", "read phone info"),
    AI("AI brain", "Questions, writing, and anything else", "use the AI brain"),
}

class KPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("k_prefs", Context.MODE_PRIVATE)

    fun isAllowed(c: Capability): Boolean = sp.getBoolean("allow_${c.name}", true)
    fun setAllowed(c: Capability, on: Boolean) = sp.edit().putBoolean("allow_${c.name}", on).apply()

    /** For sensitive actions (calls, SMS, WhatsApp): ask "yes or no?" before doing it. */
    fun mustConfirm(c: Capability): Boolean = sp.getBoolean("confirm_${c.name}", true)
    fun setConfirm(c: Capability, on: Boolean) = sp.edit().putBoolean("confirm_${c.name}", on).apply()

    // ---- AI ----
    /** API key (Groq, xAI Grok, OpenAI, OpenRouter or Gemini — detected from the key). */
    var groqKey: String
        get() = sp.getString("groq_key", "") ?: ""
        set(v) = sp.edit().putString("groq_key", v).apply()

    /** Model chosen by you, or "auto". */
    var groqModel: String
        get() = sp.getString("ai_model_choice", "auto") ?: "auto"
        set(v) = sp.edit().putString("ai_model_choice", v).apply()

    /** The model K found working last time (used when the choice is "auto"). */
    var aiResolvedModel: String
        get() = sp.getString("ai_resolved_model", "") ?: ""
        set(v) = sp.edit().putString("ai_resolved_model", v).apply()

    /** Result of the last AI test, shown on the key card. */
    var aiStatus: String
        get() = sp.getString("ai_status", "") ?: ""
        set(v) = sp.edit().putString("ai_status", v).apply()

    var aiOk: Boolean
        get() = sp.getBoolean("ai_ok", false)
        set(v) = sp.edit().putBoolean("ai_ok", v).apply()

    /** False until the first-time setup page has been seen. After that K opens on the Home screen. */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    // ---- Listening ----
    var wakeEnabled: Boolean
        get() = sp.getBoolean("wake_enabled", false)
        set(v) = sp.edit().putBoolean("wake_enabled", v).apply()

    /** Extra microphone boost for quiet / slow voices (1 = off … 6 = strong). */
    var micBoost: Float
        get() = sp.getFloat("mic_boost", 4f)
        set(v) = sp.edit().putFloat("mic_boost", v).apply()

    // ---- Voice ID: respond only to your voice ----
    var voiceProfile: FloatArray?
        get() = sp.getString("voice_profile", null)?.let { VoiceId.decode(it) }
        set(v) = sp.edit().putString("voice_profile", v?.let { VoiceId.encode(it) }).apply()

    var voiceLock: Boolean
        get() = sp.getBoolean("voice_lock", false)
        set(v) = sp.edit().putBoolean("voice_lock", v).apply()

    /** Similarity needed to accept a "Hey K" as you (0.25 loose … 0.80 strict). */
    var voiceThreshold: Float
        get() = sp.getFloat("voice_threshold", 0.45f)
        set(v) = sp.edit().putFloat("voice_threshold", v).apply()

    var voiceConsistency: Float
        get() = sp.getFloat("voice_consistency", 0f)
        set(v) = sp.edit().putFloat("voice_consistency", v).apply()

    /** Score of the most recent "Hey K", to help tune strictness. -1 = none yet. */
    var lastVoiceScore: Float
        get() = sp.getFloat("last_voice_score", -1f)
        set(v) = sp.edit().putFloat("last_voice_score", v).apply()

    /** Your voice samples (fingerprints). First [voiceBaseCount] come from training; later ones are learned. */
    var voiceSamples: List<FloatArray>
        get() = sp.getString("voice_samples_v2", null)
            ?.split(";")?.mapNotNull { VoiceId.decode(it) } ?: emptyList()
        set(v) = sp.edit().putString("voice_samples_v2", v.joinToString(";") { VoiceId.encode(it) }).apply()

    var voiceBaseCount: Int
        get() = sp.getInt("voice_base_count", 0)
        set(v) = sp.edit().putInt("voice_base_count", v).apply()

    val voiceTrained: Boolean get() = voiceSamples.size >= 3

    /** Voice ID is on and trained. */
    val voiceIdActive: Boolean get() = voiceLock && voiceTrained

    // ---- Unlock with PIN ----
    var unlockEnabled: Boolean
        get() = sp.getBoolean("unlock_enabled", false)
        set(v) = sp.edit().putBoolean("unlock_enabled", v).apply()

    var pinEncrypted: String
        get() = sp.getString("pin_enc", "") ?: ""
        set(v) = sp.edit().putString("pin_enc", v).apply()

    // ---- Kept for older versions of the project (floating button) ----
    var bubble: Boolean
        get() = sp.getBoolean("bubble", false)
        set(v) = sp.edit().putBoolean("bubble", v).apply()
    var bubbleX: Int
        get() = sp.getInt("bubble_x", -1)
        set(v) = sp.edit().putInt("bubble_x", v).apply()
    var bubbleY: Int
        get() = sp.getInt("bubble_y", -1)
        set(v) = sp.edit().putInt("bubble_y", v).apply()

    /** Text-to-speech voice name; empty = auto-pick a Jarvis-like British male voice. */
    var voiceName: String
        get() = sp.getString("tts_voice", "") ?: ""
        set(v) = sp.edit().putString("tts_voice", v).apply()

    /** K's speaking character on the phone voice: jarvis, friday, butler, natural. */
    var voiceStyle: String
        get() = sp.getString("voice_style", "jarvis") ?: "jarvis"
        set(v) = sp.edit().putString("voice_style", v).apply()

    /** Grok character voice (ara, eve, leo, rex, sal). Empty = use the phone's voice. */
    var grokVoice: String
        get() = sp.getString("grok_voice", "") ?: ""
        set(v) = sp.edit().putString("grok_voice", v).apply()

    /** Optional xAI key used only for Grok voices, when the AI brain uses another provider. */
    var voiceKey: String
        get() = sp.getString("voice_key", "") ?: ""
        set(v) = sp.edit().putString("voice_key", v).apply()

    /** The xAI key K can use for Grok voices: the AI brain key if it's xAI, else the voice key. */
    val xaiVoiceKey: String
        get() = groqKey.trim().takeIf { it.startsWith("xai-") } ?: voiceKey.trim()
}
