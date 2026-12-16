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
    WHATSAPP("WhatsApp", "“WhatsApp Appa saying reached home” (you tap send)", "open WhatsApp chats", false,
        arrayOf(Manifest.permission.READ_CONTACTS)),
    OPEN_APPS("Open apps", "“Open Instagram”", "open apps"),
    FLASHLIGHT("Flashlight", "“Turn on the torch”", "use the flashlight"),
    ALARMS("Alarms & timers", "“Wake me up at 6:30 am”, “Timer for 10 minutes”", "set alarms or timers"),
    VOLUME("Volume & media", "“Volume up”, “Pause”, “Next song”", "change the volume or media"),
    NAVIGATION("Maps", "“Navigate to Madikeri”", "start navigation"),
    SEARCH("Google & YouTube", "“Search coffee prices today”, “Play lo-fi on YouTube”", "search the web"),
    CAMERA("Camera", "“Take a selfie”", "open the camera"),
    PANELS("Wi-Fi, Bluetooth & data", "“Turn on Wi-Fi” opens the quick panel", "open settings panels"),
    INFO("Time, date & battery", "“What's the time?”, “Battery level”", "read phone info"),
    SCREEN("Control apps on screen", "“Scroll down”, “Tap Subscribe”, “Search Arijit songs”, “Go back”", "control the screen"),
    AI("AI fallback (Groq)", "Anything K doesn't know goes to the AI. Needs internet and a key.", "use the AI brain"),
}

class KPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("k_prefs", Context.MODE_PRIVATE)

    fun isAllowed(c: Capability): Boolean = sp.getBoolean("allow_${c.name}", true)
    fun setAllowed(c: Capability, on: Boolean) = sp.edit().putBoolean("allow_${c.name}", on).apply()

    /** For sensitive actions (calls, SMS): ask "yes or no?" before doing it. */
    fun mustConfirm(c: Capability): Boolean = sp.getBoolean("confirm_${c.name}", true)
    fun setConfirm(c: Capability, on: Boolean) = sp.edit().putBoolean("confirm_${c.name}", on).apply()

    var groqKey: String
        get() = sp.getString("groq_key", "") ?: ""
        set(v) = sp.edit().putString("groq_key", v).apply()

    var groqModel: String
        get() = sp.getString("groq_model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = sp.edit().putString("groq_model", v).apply()

    var wakeEnabled: Boolean
        get() = sp.getBoolean("wake_enabled", false)
        set(v) = sp.edit().putBoolean("wake_enabled", v).apply()

    // ---- Voice ID: "Hey K" only works for your voice ----
    var voiceProfile: FloatArray?
        get() = sp.getString("voice_profile", null)?.let { VoiceId.decode(it) }
        set(v) = sp.edit().putString("voice_profile", v?.let { VoiceId.encode(it) }).apply()

    var voiceLock: Boolean
        get() = sp.getBoolean("voice_lock", false)
        set(v) = sp.edit().putBoolean("voice_lock", v).apply()

    /** Cosine-similarity needed to accept a "Hey K" as you (0.30 loose … 0.85 strict). */
    var voiceThreshold: Float
        get() = sp.getFloat("voice_threshold", 0.45f)
        set(v) = sp.edit().putFloat("voice_threshold", v).apply()

    var voiceConsistency: Float
        get() = sp.getFloat("voice_consistency", 0f)
        set(v) = sp.edit().putFloat("voice_consistency", v).apply()

    /** Score of the most recent "Hey K" heard, to help tune strictness. -1 = none yet. */
    var lastVoiceScore: Float
        get() = sp.getFloat("last_voice_score", -1f)
        set(v) = sp.edit().putFloat("last_voice_score", v).apply()

    // ---- Floating K button ----
    var bubble: Boolean
        get() = sp.getBoolean("bubble", true)
        set(v) = sp.edit().putBoolean("bubble", v).apply()
    var bubbleX: Int
        get() = sp.getInt("bubble_x", -1)
        set(v) = sp.edit().putInt("bubble_x", v).apply()
    var bubbleY: Int
        get() = sp.getInt("bubble_y", -1)
        set(v) = sp.edit().putInt("bubble_y", v).apply()

    // ---- Security & voice ----
    var faceLock: Boolean
        get() = sp.getBoolean("face_lock", false)
        set(v) = sp.edit().putBoolean("face_lock", v).apply()

    /** Text-to-speech voice name; empty = auto-pick a Jarvis-like British male voice. */
    var voiceName: String
        get() = sp.getString("tts_voice", "") ?: ""
        set(v) = sp.edit().putString("tts_voice", v).apply()

    companion object {
        const val DEFAULT_MODEL = "llama-3.3-70b-versatile"
        const val ENROLL_SAMPLES = 5
    }
}
