package com.kariappa.k

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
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
import org.vosk.SpeakerModel
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService

/**
 * Always-on, offline listener (Vosk) in a foreground service. Two modes:
 *
 *  • WAKE mode   – only listens for "Hey K" (+ checks it's your voice).
 *  • ACTIVE mode – for 10 minutes after you last used K, no "Hey K" needed:
 *                  anything YOU say that sounds like a command is carried out.
 *                  10 minutes of silence → back to WAKE mode.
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

        /**
         * Ways the detector may hear "Hey K". Words missing from the model's
         * vocabulary are skipped by Vosk, so listing extra spellings is safe.
         */
        const val GRAMMAR = """["hey kay", "hey k", "hey key", "hey kaye", "hey cay", "hi kay", "okay kay", "ok kay", "okay k", "[unk]"]"""

        @Volatile
        var isRunning = false
            private set

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, WakeWordService::class.java))
        }

        /** Release the mic (K's screen is about to listen with Google's recognizer). */
        fun pause(ctx: Context) {
            if (isRunning) runCatching {
                ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_PAUSE))
            }
        }

        /** K's screen closed: listen again, in ACTIVE mode for the next 10 minutes. */
        fun resume(ctx: Context) {
            if (isRunning) runCatching {
                ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_RESUME))
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var model: Model? = null
    private var speakerModel: SpeakerModel? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private var activeMic = false          // is the current recognizer in ACTIVE (full vocabulary) mode?
    private var paused = false
    private var loading = false
    private var lastTrigger = 0L
    private var activeUntil = 0L
    private var watchdog: Job? = null
    private var activeTimer: Job? = null
    private var noteReset: Job? = null

    private val isActive get() = SystemClock.elapsedRealtime() < activeUntil

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Speaker.shared(this) // warm up K's voice now, so replies are instant later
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
                return START_STICKY
            }
            ACTION_RESUME -> {
                paused = false
                extendActive()
                restartListening()
                return START_STICKY
            }
        }

        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        if (model == null) loadModel() else restartListening()
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        createChannels()
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(idleText()), type)
            true
        } catch (e: Exception) {
            // Android 14+ won't start a mic service from the background. Opening the K app restarts it.
            Log.w(TAG, "Can't go foreground", e)
            false
        }
    }

    private fun loadModel() {
        if (loading) return
        loading = true
        scope.launch {
            try {
                updateNotification("Getting “Hey K” ready…")
                VoskModels.ensure(this@WakeWordService)
                withContext(Dispatchers.IO) {
                    model = Model(VoskModels.path(this@WakeWordService))
                    speakerModel = runCatching { SpeakerModel(VoskModels.speakerPath(this@WakeWordService)) }.getOrNull()
                }
                updateNotification(idleText())
                restartListening()
            } catch (e: Exception) {
                Log.e(TAG, "Model load failed", e)
                updateNotification("Couldn't load the voice models. Open K and tap Download.")
            } finally {
                loading = false
            }
        }
    }

    // ---------------- Mic ----------------

    private fun restartListening() {
        stopListening()
        startListening()
    }

    private fun startListening() {
        if (paused || speech != null) return
        val m = model ?: return
        try {
            val active = isActive
            val rec = if (active) Recognizer(m, 16000f) else Recognizer(m, 16000f, GRAMMAR)
            speakerModel?.let { rec.setSpeakerModel(it) }
            recognizer = rec
            activeMic = active
            speech = SpeechService(rec, 16000f).also { it.startListening(this) }
            updateNotification(idleText())
        } catch (e: Exception) {
            Log.e(TAG, "Mic start failed", e)
            stopListening()
            scope.launch { delay(3000); startListening() }
        }
    }

    private fun stopListening() {
        speech?.let {
            it.stop()
            it.shutdown()
        }
        speech = null
        recognizer?.close()
        recognizer = null
    }

    private fun extendActive() {
        activeUntil = SystemClock.elapsedRealtime() + ACTIVE_WINDOW_MS
        activeTimer?.cancel()
        activeTimer = scope.launch {
            delay(ACTIVE_WINDOW_MS + 500)
            // 10 minutes of silence: back to "Hey K" only.
            if (!paused && activeMic) restartListening() else updateNotification(idleText())
        }
    }

    private fun idleText() = if (isActive) "Active: just speak, no “Hey K” needed" else "Say “Hey K” to talk"

    // ---------------- Vosk callbacks (main thread) ----------------

    override fun onPartialResult(hypothesis: String?) {
        // Fast path only when voice lock is off; with voice lock we wait for the full
        // result, because only that carries the voice fingerprint.
        if (activeMic || voiceLockActive()) return
        val text = runCatching { org.json.JSONObject(hypothesis ?: "").optString("partial") }.getOrDefault("")
        if (VoiceId.WAKE.containsMatchIn(text)) trigger(null)
    }

    override fun onResult(hypothesis: String?) {
        val text = VoiceId.text(hypothesis).trim()
        if (text.isBlank() || text == "[unk]") return

        val isWake = VoiceId.WAKE.containsMatchIn(text)
        if (!activeMic && !isWake) return

        // ---- Voice ID ----
        val prefs = KPrefs(this)
        val profile = prefs.voiceProfile
        if (prefs.voiceLock && profile != null) {
            val vec = VoiceId.speakerVector(hypothesis)
            if (vec != null) {
                val score = VoiceId.cosine(vec, profile)
                prefs.lastVoiceScore = score
                val ok = score >= prefs.voiceThreshold
                Log.d(TAG, "\"$text\" voice %.2f / needs %.2f".format(score, prefs.voiceThreshold))
                if (!ok) {
                    if (isWake) flashNote("Heard “Hey K” but voice didn't match (%.2f, needs %.2f)".format(score, prefs.voiceThreshold))
                    return
                }
            }
            // No fingerprint (very short sound): let it through rather than ignore you.
        }

        if (isWake) {
            // Anything said after "Hey K" in the same breath, e.g. "Hey K open YouTube"
            val rest = CommandParser.normalize(text)
            trigger(if (activeMic && rest.split(" ").size >= 2) rest else null)
            return
        }

        // ---- ACTIVE mode: you spoke without "Hey K" ----
        val cmd = CommandParser.parse(text)
        if (cmd !is Command.Unknown || looksLikeRequest(text)) {
            trigger(text)
        }
    }

    override fun onFinalResult(hypothesis: String?) {}

    override fun onError(exception: Exception?) {
        Log.w(TAG, "Vosk error", exception)
        stopListening()
        scope.launch { delay(2000); startListening() }
    }

    override fun onTimeout() = restartListening()

    private fun voiceLockActive(): Boolean {
        val p = KPrefs(this)
        return p.voiceLock && p.voiceProfile != null
    }

    /** In ACTIVE mode, free questions count only if they clearly sound like a request to K. */
    private fun looksLikeRequest(text: String) = Regex(
        """^(?:k\s+|kay\s+)?(?:what|who|whom|whose|when|where|why|how|which|tell me|explain|show me|find|remind|is|are|can|could|should|do|does|will|give me|help)\b"""
    ).containsMatchIn(text.lowercase()) && text.split(" ").size >= 3

    // ---------------- Trigger ----------------

    /** Opens K. [text] = a command already heard (ACTIVE mode), or null to start listening. */
    private fun trigger(text: String?) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 1500) return
        lastTrigger = now

        paused = true
        stopListening()
        extendActive()
        buzz()

        val intent = Intent(this, AssistantActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AssistantActivity.EXTRA_FROM_WAKE, true)
        if (text != null) intent.putExtra(AssistantActivity.EXTRA_TEXT, text)

        // "Display over other apps" lets a background service open K directly.
        val launched = Settings.canDrawOverlays(this) && runCatching { startActivity(intent) }.isSuccess
        if (!launched) showTapToTalk(intent)

        // Safety net: if K never opens (or closes oddly), start listening again.
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(if (launched) 6_000 else 20_000)
            while (AssistantActivity.isAlive) delay(1_000)
            if (paused) {
                paused = false
                restartListening()
            }
        }
    }

    private fun buzz() {
        runCatching {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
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
                description = "Used when K can't open over other apps"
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

    /** Shows a message in the listener notification for a few seconds (helps tune Voice ID). */
    private fun flashNote(text: String) {
        updateNotification(text)
        noteReset?.cancel()
        noteReset = scope.launch { delay(5000); updateNotification(idleText()) }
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
        model?.close()
        model = null
        speakerModel?.close()
        speakerModel = null
        scope.cancel()
        super.onDestroy()
    }
}
