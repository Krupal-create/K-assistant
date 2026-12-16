package com.kariappa.k

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import android.speech.RecognitionListener as GoogleListener

/**
 * K's always-on listener (foreground service).
 *
 *  • WAKE mode   – offline Vosk listens only for "Hey K" / "Hi K" (low battery).
 *  • ACTIVE mode – for 10 minutes after you use K: Google's accurate speech
 *                  recognizer listens continuously, so you can just speak.
 *                  Commands for the app on screen ("scroll down", "search …",
 *                  "tap Subscribe") run directly on that app. 10 minutes of
 *                  silence → back to WAKE mode.
 *
 * Also shows the floating K button, and what K heard in the notification.
 */
class WakeWordService : Service(), RecognitionListener {

    companion object {
        private const val TAG = "K-Wake"
        private const val CHANNEL_ID = "k_wake"
        private const val ALERT_CHANNEL_ID = "k_alert"
        private const val NOTIF_ID = 1
        const val ALERT_ID = 2
        const val ACTIVE_WINDOW_MS = 10 * 60 * 1000L

        private const val ACTION_STOP = "com.kariappa.k.STOP"
        private const val ACTION_PAUSE = "com.kariappa.k.PAUSE"
        private const val ACTION_RESUME = "com.kariappa.k.RESUME"
        private const val ACTION_REFRESH = "com.kariappa.k.REFRESH"

        /** Phrases the offline detector listens for. Words the model doesn't know are skipped safely. */
        const val GRAMMAR = """["hey k", "hey kay", "hey key", "hey cay", "hey okay", "hi k", "hi kay", "hi key", "hi okay", "okay k", "okay kay", "[unk]"]"""

        @Volatile
        var isRunning = false
            private set

        /** Last problem, shown in K's settings and the test screen. */
        @Volatile
        var lastError: String? = null

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, WakeWordService::class.java))
        }

        /** Release the mic (K's popup or the test screen is about to use it). */
        fun pause(ctx: Context) {
            if (isRunning) runCatching {
                ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_PAUSE))
            }
        }

        /** K's popup closed: listen again, in ACTIVE mode for the next 10 minutes. */
        fun resume(ctx: Context) {
            if (isRunning) runCatching {
                ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_RESUME))
            }
        }

        /** Settings changed (e.g. floating button on/off). */
        fun refresh(ctx: Context) {
            if (isRunning) runCatching {
                ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_REFRESH))
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Offline (Vosk)
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private var voskActiveMode = false

    // Online (Google) for ACTIVE mode
    private var google: SpeechRecognizer? = null
    private var googleListening = false
    private var googleFailures = 0
    private var useGoogle = true

    private var paused = false
    private var loading = false
    private var lastTrigger = 0L
    private var activeUntil = 0L
    private var watchdog: Job? = null
    private var activeTimer: Job? = null
    private var noteReset: Job? = null
    private var bubble: FloatingBubble? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val isActive get() = SystemClock.elapsedRealtime() < activeUntil

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Speaker.shared(this) // warm up K's voice so the popup can answer instantly
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                KPrefs(this).wakeEnabled = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                paused = true
                stopListening()
                syncBubble()
                return START_STICKY
            }
            ACTION_RESUME -> {
                paused = false
                extendActive()
                restartListening()
                syncBubble()
                return START_STICKY
            }
            ACTION_REFRESH -> {
                syncBubble()
                return START_STICKY
            }
        }

        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        holdWakeLock()
        syncBubble()
        if (model == null) loadModel() else restartListening()
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        createChannels()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            lastError = "Microphone permission is missing"
        }
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(idleText()), type)
            true
        } catch (e: Throwable) {
            lastError = "Android blocked the listener from starting: ${e.javaClass.simpleName}. Open K once."
            Log.w(TAG, "Can't go foreground", e)
            false
        }
    }

    private fun holdWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "K:listener")
            .apply { setReferenceCounted(false); acquire() }
    }

    private fun loadModel() {
        if (loading) return
        loading = true
        scope.launch {
            try {
                updateNotification("Getting “Hey K” ready…")
                VoskModels.ensure(this@WakeWordService)
                model = withContext(Dispatchers.IO) { Model(VoskModels.path(this@WakeWordService)) }
                lastError = null
                updateNotification(idleText())
                restartListening()
            } catch (e: Throwable) { // Throwable: also catches native-library load errors
                lastError = "Couldn't load the voice model: ${e.javaClass.simpleName} ${e.message.orEmpty()}".take(160)
                Log.e(TAG, "Model load failed", e)
                updateNotification("Couldn't load the voice model. Open K → Test “Hey K”.")
            } finally {
                loading = false
            }
        }
    }

    // ---------------- Choosing the listener ----------------

    private fun restartListening() {
        stopListening()
        startListening()
    }

    private fun startListening() {
        if (paused || speech != null || googleListening) return
        if (isActive && useGoogle && SpeechRecognizer.isRecognitionAvailable(this)) startGoogle() else startVosk()
        updateNotification(idleText())
    }

    private fun stopListening() {
        speech?.let {
            runCatching { it.stop() }
            runCatching { it.shutdown() }
        }
        speech = null
        runCatching { recognizer?.close() }
        recognizer = null
        if (googleListening) {
            googleListening = false
            runCatching { google?.cancel() }
        }
    }

    private fun extendActive() {
        activeUntil = SystemClock.elapsedRealtime() + ACTIVE_WINDOW_MS
        useGoogle = true
        googleFailures = 0
        activeTimer?.cancel()
        activeTimer = scope.launch {
            delay(ACTIVE_WINDOW_MS + 500)
            // 10 minutes of silence: back to "Hey K" only.
            if (!paused) restartListening()
            syncBubble()
        }
        syncBubble()
    }

    private fun idleText() =
        if (isActive) "Active: just speak (no “Hey K” needed)" else "Say “Hey K” or “Hi K”"

    // ---------------- Offline Vosk ----------------

    private fun startVosk() {
        val m = model ?: return
        try {
            val active = isActive
            // WAKE mode: grammar = only "Hey K" phrases (precise). ACTIVE fallback: full vocabulary.
            val rec = if (active) Recognizer(m, 16000f) else Recognizer(m, 16000f, GRAMMAR)
            recognizer = rec
            voskActiveMode = active
            speech = SpeechService(rec, 16000f).also { it.startListening(this) }
        } catch (e: Throwable) {
            lastError = "Microphone failed to start: ${e.javaClass.simpleName} ${e.message.orEmpty()}".take(160)
            Log.e(TAG, "Mic start failed", e)
            stopListening()
            scope.launch { delay(3000); startListening() }
        }
    }

    override fun onPartialResult(hypothesis: String?) {
        if (voskActiveMode) return
        val text = VoiceId.text(hypothesis, "partial")
        if (VoiceId.WAKE.containsMatchIn(text)) trigger(null)
    }

    override fun onResult(hypothesis: String?) {
        val text = VoiceId.text(hypothesis).trim()
        if (text.isBlank() || text == "[unk]") return
        if (voskActiveMode) handleSpeech(listOf(text))
        else if (VoiceId.WAKE.containsMatchIn(text)) trigger(null)
        else flashNote("Heard: “$text”")
    }

    override fun onFinalResult(hypothesis: String?) {}

    override fun onError(exception: Exception?) {
        lastError = "Microphone error: ${exception?.message.orEmpty()}".take(160)
        Log.w(TAG, "Vosk error", exception)
        stopListening()
        scope.launch { delay(2000); startListening() }
    }

    override fun onTimeout() = restartListening()

    // ---------------- Google (ACTIVE mode) ----------------

    private fun startGoogle() {
        val r = google ?: SpeechRecognizer.createSpeechRecognizer(this).also {
            it.setRecognitionListener(googleListener)
            google = it
        }
        googleListening = true
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        })
    }

    private fun googleNext(delayMs: Long) {
        scope.launch {
            delay(delayMs)
            if (!paused && !googleListening && speech == null) startListening()
        }
    }

    private val googleListener = object : GoogleListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onResults(results: Bundle?) {
            if (!googleListening) return
            googleListening = false
            googleFailures = 0
            val alts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            if (alts.isNotEmpty()) handleSpeech(alts)
            googleNext(100)
        }

        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_CLIENT && !googleListening) return // our own cancel
            if (!googleListening) return
            googleListening = false
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> googleNext(100)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> googleNext(600)
                else -> {
                    // e.g. not allowed to listen in the background on this phone, or no internet.
                    if (++googleFailures >= 3) {
                        useGoogle = false
                        lastError = "Google speech can't listen in the background here (error $error). Using offline listening."
                        flashNote("Using offline listening")
                    }
                    googleNext(1000)
                }
            }
        }
    }

    // ---------------- What to do with what you said (ACTIVE mode) ----------------

    private fun handleSpeech(alternatives: List<String>) {
        val raw = CommandParser.best(alternatives).trim()
        if (raw.isBlank()) return
        val lower = raw.lowercase()
        val isWake = VoiceId.WAKE.containsMatchIn(lower)
        val said = if (isWake) CommandParser.normalize(raw) else raw
        if (said.isBlank()) {
            trigger(null)                // just "Hey K"
            return
        }
        flashNote("Heard: “$said”")

        val cmd = ScreenControl.forContext(this, CommandParser.parse(said))
        val prefs = KPrefs(this)

        // Commands for the app on screen run right here, without covering it with K's popup.
        if (ScreenControl.isScreenCommand(cmd) || cmd is Command.Media) {
            val cap = cmd.capability
            if (cap != null && !prefs.isAllowed(cap)) {
                flashNote("K isn't allowed to ${cap.verb}")
                return
            }
            extendActive()
            buzz()
            if (cmd is Command.Media) ScreenControl.media(this, cmd.key)
            else ScreenControl.perform(this, cmd, 0) { msg -> flashNote(msg) }
            return
        }

        // Everything else (open app, call, questions…) goes through K's popup.
        if (isWake || cmd !is Command.Unknown || looksLikeRequest(said)) trigger(said)
    }

    /** Free questions count only if they clearly sound like a request to K. */
    private fun looksLikeRequest(text: String) = Regex(
        """^(?:what|who|whom|whose|when|where|why|how|which|tell me|explain|show me|find|remind|can you|could you|will you|give me|help)\b"""
    ).containsMatchIn(text.lowercase()) && text.split(" ").size >= 3

    // ---------------- Trigger ----------------

    /** Opens K's popup. [text] = a command already heard, or null to start listening. */
    private fun trigger(text: String?) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 1500) return
        lastTrigger = now

        paused = true
        stopListening()
        bubble?.hide()
        buzz()
        if (text == null) flashNote("Heard “Hey K”: opening K")

        val intent = Intent(this, AssistantActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AssistantActivity.EXTRA_FROM_WAKE, true)
        if (text != null) intent.putExtra(AssistantActivity.EXTRA_TEXT, text)

        // "Display over other apps" lets a background service open K directly.
        val launched = Settings.canDrawOverlays(this) && runCatching { startActivity(intent) }.isSuccess
        // Screen off or locked: the full-screen alert wakes the screen and shows K over the lock screen.
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(PowerManager::class.java).isInteractive
        if (!launched || locked) showTapToTalk(intent)

        // Safety net: if K never opens (or closes oddly), start listening again.
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(if (launched) 8_000 else 20_000)
            while (AssistantActivity.isAlive) delay(1_000)
            if (paused) {
                paused = false
                restartListening()
                syncBubble()
            }
        }
    }

    private fun buzz() {
        runCatching {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    // ---------------- Floating button ----------------

    private fun syncBubble() {
        val want = KPrefs(this).bubble && Settings.canDrawOverlays(this) && !paused
        if (want) {
            val b = bubble ?: FloatingBubble(
                this,
                onTap = { trigger(null) },
                onLongPress = {
                    runCatching {
                        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
            ).also { bubble = it }
            b.show()
            b.setActive(isActive)
        } else {
            bubble?.hide()
        }
    }

    // ---------------- Notifications ----------------

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Hey K listener", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while K listens for “Hey K”"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, "K pop-up", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Opens K over the lock screen or when it can't pop up by itself"
            }
        )
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val talk = PendingIntent.getActivity(
            this, 10, Intent(this, AssistantActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags
        )
        val stop = PendingIntent.getService(
            this, 11, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), flags
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_k_small)
            .setContentTitle("K is listening")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(talk)
            .addAction(0, "Stop", stop)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun flashNote(text: String) {
        updateNotification(text)
        noteReset?.cancel()
        noteReset = scope.launch { delay(4000); updateNotification(idleText()) }
    }

    private fun showTapToTalk(intent: Intent) {
        val pi = PendingIntent.getActivity(this, 12, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_k_small)
            .setContentTitle("Yes, sir? Tap to talk to K")
            .setContentText("Allow “Display over other apps” so K opens by itself")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .setTimeoutAfter(15_000)
            .build()
        getSystemService(NotificationManager::class.java).notify(ALERT_ID, n)
    }

    override fun onDestroy() {
        isRunning = false
        watchdog?.cancel()
        activeTimer?.cancel()
        noteReset?.cancel()
        stopListening()
        runCatching { google?.destroy() }
        google = null
        runCatching { model?.close() }
        model = null
        bubble?.hide()
        bubble = null
        runCatching { wakeLock?.release() }
        scope.cancel()
        super.onDestroy()
    }
}
