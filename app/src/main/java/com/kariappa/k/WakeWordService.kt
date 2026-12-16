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
import android.os.IBinder
import android.os.PowerManager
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
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService

/**
 * Listens for "Hey K" / "Hi K" fully offline (Vosk), in a foreground service.
 * When it hears it, it frees the mic and opens [AssistantActivity] (the popup),
 * which does the real speech-to-text with Google's recognizer.
 *
 * The notification shows what the detector heard, to make problems easy to spot.
 */
class WakeWordService : Service(), RecognitionListener {

    companion object {
        private const val TAG = "K-Wake"
        private const val CHANNEL_ID = "k_wake"
        private const val ALERT_CHANNEL_ID = "k_alert"
        private const val NOTIF_ID = 1
        const val ALERT_ID = 2

        private const val ACTION_STOP = "com.kariappa.k.STOP"
        private const val ACTION_PAUSE = "com.kariappa.k.PAUSE"
        private const val ACTION_RESUME = "com.kariappa.k.RESUME"

        /** Phrases the detector listens for. Words the model doesn't know are skipped safely. */
        const val GRAMMAR = """["hey k", "hey kay", "hey key", "hey cay", "hey okay", "hi k", "hi kay", "hi key", "hi okay", "okay k", "okay kay", "[unk]"]"""

        @Volatile
        var isRunning = false
            private set

        /** Last problem, shown in K's settings. */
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

        fun resume(ctx: Context) {
            if (isRunning) runCatching {
                ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_RESUME))
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private var paused = false
    private var loading = false
    private var lastTrigger = 0L
    private var watchdog: Job? = null
    private var noteReset: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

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
                return START_STICKY
            }
            ACTION_RESUME -> {
                paused = false
                startListening()
                return START_STICKY
            }
        }

        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        holdWakeLock()
        if (model == null) loadModel() else startListening()
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        createChannels()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            lastError = "Microphone permission is missing"
        }
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification("Say “Hey K” or “Hi K”"), type)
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
                updateNotification("Say “Hey K” or “Hi K”")
                startListening()
            } catch (e: Throwable) { // Throwable: also catches native-library load errors
                lastError = "Couldn't load the voice model: ${e.javaClass.simpleName} ${e.message.orEmpty()}".take(160)
                Log.e(TAG, "Model load failed", e)
                updateNotification("Couldn't load the voice model. Open K → Test “Hey K”.")
            } finally {
                loading = false
            }
        }
    }

    private fun startListening() {
        if (paused || speech != null) return
        val m = model ?: return
        try {
            val rec = Recognizer(m, 16000f, GRAMMAR)
            recognizer = rec
            speech = SpeechService(rec, 16000f).also { it.startListening(this) }
        } catch (e: Throwable) {
            lastError = "Microphone failed to start: ${e.javaClass.simpleName} ${e.message.orEmpty()}".take(160)
            Log.e(TAG, "Mic start failed", e)
            stopListening()
            scope.launch { delay(3000); startListening() }
        }
    }

    private fun stopListening() {
        speech?.let {
            runCatching { it.stop() }
            runCatching { it.shutdown() }
        }
        speech = null
        runCatching { recognizer?.close() }
        recognizer = null
    }

    // ---------------- Vosk callbacks (main thread) ----------------

    override fun onPartialResult(hypothesis: String?) {
        val text = VoiceId.text(hypothesis, "partial")
        if (VoiceId.WAKE.containsMatchIn(text)) trigger()
    }

    override fun onResult(hypothesis: String?) {
        val text = VoiceId.text(hypothesis).trim()
        if (text.isBlank() || text == "[unk]") return
        if (VoiceId.WAKE.containsMatchIn(text)) trigger() else flashNote("Heard: “$text”")
    }

    override fun onFinalResult(hypothesis: String?) {}

    override fun onError(exception: Exception?) {
        lastError = "Microphone error: ${exception?.message.orEmpty()}".take(160)
        Log.w(TAG, "Vosk error", exception)
        stopListening()
        scope.launch { delay(2000); startListening() }
    }

    override fun onTimeout() {
        stopListening()
        startListening()
    }

    // ---------------- Trigger ----------------

    private fun trigger() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 2000) return
        lastTrigger = now

        paused = true
        stopListening()
        buzz()
        flashNote("Heard “Hey K”: opening K")

        val intent = Intent(this, AssistantActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AssistantActivity.EXTRA_FROM_WAKE, true)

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
                startListening()
            }
        }
    }

    private fun buzz() {
        runCatching {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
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
        noteReset = scope.launch { delay(4000); updateNotification("Say “Hey K” or “Hi K”") }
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
        noteReset?.cancel()
        stopListening()
        runCatching { model?.close() }
        model = null
        runCatching { wakeLock?.release() }
        scope.cancel()
        super.onDestroy()
    }
}
