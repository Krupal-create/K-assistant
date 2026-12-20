package com.kariappa.k

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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

/**
 * K's always-on service.
 *  • Waiting: the offline detector (with voice boost) listens for "Hey K" / "Hi K". Works without internet.
 *  • Talking: a [KSession] runs; K's panel floats at the bottom of the screen (or shows on the
 *    lock screen) and keeps listening while you use apps.
 */
class WakeWordService : Service() {

    companion object {
        private const val TAG = "K-Wake"
        private const val CHANNEL_ID = "k_wake"
        private const val ALERT_CHANNEL_ID = "k_alert"
        private const val NOTIF_ID = 1
        const val ALERT_ID = 2
        private const val RESTART_ID = 3

        private const val ACTION_STOP = "com.kariappa.k.STOP"
        private const val ACTION_PAUSE = "com.kariappa.k.PAUSE"
        private const val ACTION_RESUME = "com.kariappa.k.RESUME"
        private const val ACTION_TALK = "com.kariappa.k.TALK"
        private const val ACTION_REFRESH = "com.kariappa.k.REFRESH"
        private const val EXTRA_TEXT = "text"

        /** Phrases the offline detector listens for. Words the model doesn't know are skipped safely. */
        const val GRAMMAR = """["hey k", "hey kay", "hey key", "hey cay", "hey okay", "hi k", "hi kay", "hi key", "hi okay", "okay k", "okay kay", "[unk]"]"""

        @Volatile
        var isRunning = false
            private set

        /** Android muted K's microphone (K was restarted in the background). Opening K fixes it. */
        @Volatile
        var micBlocked = false

        /** Shows "K stopped listening – tap to restart". Safe to call from anywhere. */
        fun notifyRestart(ctx: Context) {
            runCatching {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(ALERT_CHANNEL_ID, "K pop-up", NotificationManager.IMPORTANCE_HIGH)
                )
                val pi = PendingIntent.getActivity(
                    ctx, 13, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val n = NotificationCompat.Builder(ctx, ALERT_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_k_small)
                    .setContentTitle("K stopped listening")
                    .setContentText("Tap to turn “Hey K” back on")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                nm.notify(RESTART_ID, n)
            }
        }

        /** True while K's floating panel is on screen. */
        @Volatile
        var panelVisible = false
            private set

        /** Last problem, shown in K's settings and the test screen. */
        @Volatile
        var lastError: String? = null

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java))
        }

        fun stop(ctx: Context) {
            KBus.session?.end()
            ctx.stopService(Intent(ctx, WakeWordService::class.java))
        }

        /** Start a conversation now (optionally with a command already heard). */
        fun talk(ctx: Context, text: String? = null) {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, WakeWordService::class.java).setAction(ACTION_TALK).putExtra(EXTRA_TEXT, text)
            )
        }

        /** Release the mic (the test screen is about to use it). */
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

        fun refresh(ctx: Context) {
            if (isRunning) runCatching {
                ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_REFRESH))
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeMic: MicLoop? = null
    private var session: KSession? = null
    private var panel: KPanel? = null
    private var paused = false
    private var loading = false
    private var lastTrigger = 0L
    private var noteReset: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                // You unlocked the phone during a conversation: move K from the lock screen to the panel.
                Intent.ACTION_USER_PRESENT -> if (session != null && panel?.isShown != true && Settings.canDrawOverlays(this@WakeWordService)) {
                    if (panel().show()) {
                        panelVisible = true
                        AssistantActivity.current?.finish()
                    }
                }
                // Screen turned off: the panel can't be seen any more, so end the conversation.
                Intent.ACTION_SCREEN_OFF -> session?.end()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Speaker.shared(this) // warm up K's voice so replies are instant
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                KPrefs(this).wakeEnabled = false
                session?.end()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                paused = true
                stopWake()
                return START_STICKY
            }
            ACTION_RESUME -> {
                paused = false
                if (session == null) startWake()
                return START_STICKY
            }
            ACTION_REFRESH -> return START_STICKY
        }

        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        holdWakeLock()
        getSystemService(NotificationManager::class.java).cancel(RESTART_ID)

        if (micBlocked) {
            // This start came from the K app (foreground), so Android allows the mic again.
            micBlocked = false
            lastError = null
            stopWake()
        }
        if (intent?.action == ACTION_TALK) {
            startSession(intent.getStringExtra(EXTRA_TEXT))
        } else if (session == null) {
            startWake()
        }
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
            lastError = "Android stopped K from starting in the background (${e.javaClass.simpleName}). Opening K restarts it."
            Log.w(TAG, "Can't go foreground", e)
            showRestartNotice()
            false
        }
    }

    private fun holdWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "K:listener")
            .apply { setReferenceCounted(false); acquire() }
    }

    private fun idleText() = when {
        session != null -> "Talking with you"
        KPrefs(this).wakeEnabled -> "Say “Hey K” or “Hi K”"
        else -> "Ready"
    }

    // ---------------- "Hey K" detector ----------------

    private fun startWake() {
        if (paused || session != null || wakeMic?.isRunning == true) return
        val prefs = KPrefs(this)
        if (!prefs.wakeEnabled) {
            stopSelf()
            return
        }
        if (loading) return
        loading = true
        scope.launch {
            try {
                if (!VoskModels.isReady(this@WakeWordService)) {
                    updateNotification("Downloading the “Hey K” model…")
                    VoskModels.ensure(this@WakeWordService)
                }
                val model = withContext(Dispatchers.IO) { VoskHolder.get(this@WakeWordService) }
                lastError = null
                // Voice ID: make sure the voice-fingerprint model is ready if "only my voice" is on.
                val voiceId = prefs.voiceIdActive &&
                    withContext(Dispatchers.IO) { VoskHolder.speaker(this@WakeWordService) } != null
                if (prefs.voiceIdActive && !voiceId) lastError = "Voice ID model is missing. Open K → Voice ID → Retrain."
                if (paused || session != null) return@launch
                wakeMic = MicLoop(model, GRAMMAR, prefs.micBoost, object : MicLoop.Listener {
                    override fun onPartial(text: String) {
                        if (VoiceId.WAKE.containsMatchIn(text)) { if (voiceId) verifyThenWake() else onWake(false) }
                    }
                    override fun onResult(text: String) {
                        if (VoiceId.WAKE.containsMatchIn(text)) { if (voiceId) verifyThenWake() else onWake(false) }
                        else flashNote("Heard: “$text”")
                    }
                    override fun onError(message: String) {
                        lastError = "Microphone: $message"
                        stopWake()
                        scope.launch { delay(3000); startWake() }
                    }
                    override fun onSilenced() {
                        micBlocked = true
                        lastError = "Android muted K's microphone in the background. Open K once to fix it."
                        updateNotification("Can't hear you. Open K to fix")
                        showRestartNotice()
                    }
                }).also { it.start() }
                // Loaded fine: clear an old "couldn't load" message.
                if (lastError?.startsWith("Couldn't load the voice model") == true) lastError = null
                updateNotification(idleText())
            } catch (e: kotlinx.coroutines.CancellationException) {
                // The loading was simply stopped (K closed or restarted) — not a real problem.
                throw e
            } catch (e: Throwable) {
                lastError = "Couldn't load the voice model: ${e.javaClass.simpleName} ${e.message.orEmpty()}".take(160)
                Log.e(TAG, "Model load failed", e)
                updateNotification("Couldn't load the voice model. Open K → Test “Hey K”.")
            } finally {
                loading = false
            }
        }
    }

    private fun stopWake() {
        wakeMic?.stop()
        wakeMic = null
    }

    private var verifying = false

    /** "Hey K" heard with Voice ID on: fingerprint exactly what was just said and compare it with your voice. */
    private fun verifyThenWake() {
        if (verifying || session != null) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 2000) return
        verifying = true
        scope.launch {
            delay(VoicePrint.CAPTURE_DELAY_MS) // let the whole "K" into the recording
            val audio = wakeMic?.snapshot(VoicePrint.WINDOW_MS)
            if (audio == null) { verifying = false; return@launch }
            val prefs = KPrefs(this@WakeWordService)
            val voice = withContext(Dispatchers.Default) { VoicePrint.fingerprint(this@WakeWordService, audio) }
            verifying = false
            if (voice == null) {
                flashNote("I couldn't hear your voice clearly. Say “Hey K” again, Sir")
                return@launch
            }
            val score = VoicePrint.score(voice, prefs.voiceSamples)
            prefs.lastVoiceScore = score
            if (score >= prefs.voiceThreshold) {
                VoicePrint.learn(prefs, voice, score)
                onWake(true)
            } else {
                flashNote(String.format(java.util.Locale.ENGLISH, "That didn't sound like you (%.2f, needs %.2f)", score, prefs.voiceThreshold))
            }
        }
    }

    private fun onWake(verified: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 2000) return
        lastTrigger = now
        buzz()
        startSession(null, verified)
    }

    // ---------------- Conversation ----------------

    private fun panel(): KPanel = panel ?: KPanel(this).also { panel = it }

    /** [verified] = started by YOUR voice (Voice ID matched). Needed for voice unlock. */
    private fun startSession(text: String?, verified: Boolean = false) {
        if (session != null) {
            // Already talking: just start listening again.
            session?.talkAgain()
            return
        }
        stopWake()
        val km = getSystemService(KeyguardManager::class.java)
        val pm = getSystemService(PowerManager::class.java)
        val locked = km.isKeyguardLocked || !pm.isInteractive

        val s = KSession(this) { onSessionEnded() }
        s.voiceVerified = verified
        session = s

        // Unlocked: the floating panel. Locked (or no overlay permission): the full-screen view.
        val panelShown = !locked && panel().show()
        panelVisible = panelShown
        if (panelShown) {
            AssistantActivity.current?.finish() // the panel takes over from the full-screen view
        } else if (AssistantActivity.current == null) {
            val intent = Intent(this, AssistantActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(AssistantActivity.EXTRA_FROM_WAKE, true)
            val launched = Settings.canDrawOverlays(this) && runCatching { startActivity(intent) }.isSuccess
            if (!launched || locked) showTapToTalk(intent)
        }
        updateNotification(idleText())
        s.begin(text)
    }

    private fun onSessionEnded() {
        session = null
        panel?.hide()
        panelVisible = false
        AssistantActivity.current?.finish()
        getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
        updateNotification(idleText())
        if (KPrefs(this).wakeEnabled) {
            scope.launch { delay(400); startWake() }
        } else {
            stopSelf()
        }
    }

    private fun buzz() {
        runCatching {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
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
            .setContentTitle("K")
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

    /** Android refused to restart K in the background (e.g. after clearing recent apps): one tap fixes it. */
    private fun showRestartNotice() = notifyRestart(this)

    private fun showTapToTalk(intent: Intent) {
        val pi = PendingIntent.getActivity(this, 12, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_k_small)
            .setContentTitle("Yes, Sir? Tap to talk to K")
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
        noteReset?.cancel()
        stopWake()
        session?.end()
        session = null
        panel?.hide()
        panelVisible = false
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { wakeLock?.release() }
        scope.cancel()
        super.onDestroy()
    }
}
