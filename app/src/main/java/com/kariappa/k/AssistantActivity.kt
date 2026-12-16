package com.kariappa.k

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * The K screen. Greets you like JARVIS, listens (Google speech-to-text, Indian
 * English), understands (offline rules → AI), confirms risky actions by voice,
 * acts, replies — and keeps the conversation going for follow-up questions.
 */
class AssistantActivity : ComponentActivity() {

    companion object {
        const val EXTRA_FROM_WAKE = "from_wake"
        /** A command already heard by the background listener (ACTIVE mode). */
        const val EXTRA_TEXT = "text"

        @Volatile
        var isAlive = false
            private set

        private val NO = Regex("""\b(?:no|nope|nah|cancel|stop|don't|do not|wait|beda|illa|nahi)\b""")
        private val YES = Regex("""\b(?:yes|yeah|yep|yup|ya|haan|han|howdu|sure|ok|okay|do it|go ahead|send|call|confirm|correct)\b""")
        private val GREETINGS = listOf("Yes, sir?", "Yes?", "Sir?", "Go ahead.")
        private val GOODBYE = Regex("""^(?:thanks?|thank you|that's all|nothing|no thanks|bye|goodbye|ok thanks)\b""")
    }

    enum class Phase { LISTENING, THINKING, SPEAKING, CONFIRM, DONE }

    var phase by mutableStateOf(Phase.SPEAKING)
        private set
    var heard by mutableStateOf("")
        private set
    var reply by mutableStateOf("")
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var confirmQuestion by mutableStateOf<String?>(null)
        private set

    /** Set when K asked you to unlock the phone; K closes after you unlock. */
    var awaitingUnlock = false

    /** Set when an action opened another app; K then steps aside (but stays in ACTIVE mode). */
    var launchedApp = false

    private lateinit var prefs: KPrefs
    private lateinit var speaker: Speaker
    private lateinit var executor: ActionExecutor
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())

    private var listeningActive = false
    private var confirming = false
    private var followUp = false
    private var pendingConfirm: (() -> Outcome)? = null
    private var pendingRetry: (() -> Outcome)? = null
    private var missedOnce = false
    private var busyRetries = 0
    private var preferOffline = true
    private var listenStartedAt = 0L
    private var createdAt = 0L
    private val history = mutableListOf<Pair<String, String>>()

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) greetAndListen() else finishWith("I need microphone access, sir. Please allow it in the K app.")
    }

    private val actionPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val retry = pendingRetry
        pendingRetry = null
        if (retry != null && result.values.all { it }) handle(retry())
        else finishWith("I can't do that without that permission, sir.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isAlive = true
        createdAt = System.currentTimeMillis()
        showOverLockScreen()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(NotificationManager::class.java)?.cancel(WakeWordService.ALERT_ID)
        WakeWordService.pause(this) // free the mic for the full recognizer

        prefs = KPrefs(this)
        speaker = Speaker.shared(this)
        executor = ActionExecutor(this, prefs)

        setContent { KTheme { ListeningScreen(this) } }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            finishWith("Speech recognition isn't available. Please install or update the Google app.")
            return
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(listener) }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            start(intent)
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        getSystemService(NotificationManager::class.java)?.cancel(WakeWordService.ALERT_ID)
        // On the lock screen K can be opened twice at once (direct + full-screen alert): ignore the duplicate.
        if (System.currentTimeMillis() - createdAt < 2500 && intent.getStringExtra(EXTRA_TEXT) == null) return
        // Called again while open ("Hey K" / tile / gesture): start fresh.
        pendingConfirm = null
        confirmQuestion = null
        missedOnce = false
        followUp = false
        launchedApp = false
        start(intent)
    }

    /** Either run the command the background listener already heard, or greet and listen. */
    private fun start(i: Intent?) {
        val text = i?.getStringExtra(EXTRA_TEXT)
        if (!text.isNullOrBlank()) {
            heard = text
            onCommand(text)
        } else {
            greetAndListen()
        }
    }

    private fun greetAndListen() {
        stopRecognizer()
        heard = ""
        reply = GREETINGS.random()
        phase = Phase.SPEAKING
        speaker.say(reply) { startListening() }
    }

    // ---------------- Listening ----------------

    fun startListening(confirm: Boolean = false) {
        val rec = recognizer ?: return
        handler.removeCallbacksAndMessages(null)
        speaker.stop()
        confirming = confirm
        if (!confirm) heard = ""
        phase = if (confirm) Phase.CONFIRM else Phase.LISTENING
        rec.cancel()
        listeningActive = true
        listenStartedAt = System.currentTimeMillis()
        rec.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            // On-device recognition is much faster when the offline English pack is installed.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            // Give you time to think, but stop soon after you finish speaking.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
        })
        // Watchdog: if the recognizer silently hangs, restart it.
        val started = listenStartedAt
        handler.postDelayed({
            if (listeningActive && listenStartedAt == started) {
                listeningActive = false
                startListening(confirming)
            }
        }, 15_000)
    }

    private fun stopRecognizer() {
        listeningActive = false
        level = 0f
        recognizer?.cancel()
    }

    /** Tap on the sphere. */
    fun talkAgain() {
        missedOnce = false
        startListening(confirm = pendingConfirm != null)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { busyRetries = 0 }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) { level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            level = 0f
            if (!confirming) phase = Phase.THINKING
        }
        override fun onError(error: Int) = onRecognitionError(error)
        override fun onResults(results: Bundle?) {
            if (!listeningActive) return
            listeningActive = false
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (text.isBlank()) {
                listeningActive = true
                onRecognitionError(SpeechRecognizer.ERROR_NO_MATCH)
                return
            }
            heard = text
            if (confirming) onConfirmAnswer(text) else onCommand(text)
        }
        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { heard = it }
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun onRecognitionError(error: Int) {
        // ERROR_CLIENT comes from the session we just cancelled. Ignore it completely,
        // otherwise the NEW session's result gets thrown away (old "opens but does nothing" bug).
        if (error == SpeechRecognizer.ERROR_CLIENT) return
        if (!listeningActive) return
        listeningActive = false
        level = 0f
        when (error) {
            11, 12, 13 -> { // server disconnected / language not supported / language pack unavailable offline
                if (preferOffline) {
                    preferOffline = false
                    startListening(confirming)
                } else finishWith("Speech recognition isn't working right now, sir.")
            }
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> when {
                confirming -> finishWith("Alright, I'll leave it.")
                followUp -> closeQuietly()          // conversation over; background listener takes over
                !missedOnce -> {
                    missedOnce = true
                    reply = "Sorry sir, I didn't catch that."
                    phase = Phase.SPEAKING
                    speaker.say(reply) { startListening() }
                }
                else -> finishWith("I'll be here if you need me.")
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                if (busyRetries++ < 3) handler.postDelayed({ startListening(confirming) }, 400)
                else finishWith("The microphone is busy right now.")
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> finishWith("I need microphone access, sir.")
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                finishWith("I need internet for that, sir. Try again in a moment.")
            else -> finishWith("Something went wrong with speech. Please try again.")
        }
    }

    // ---------------- Understanding & acting ----------------

    private fun onCommand(text: String) {
        phase = Phase.THINKING
        reply = ""
        if (followUp && GOODBYE.containsMatchIn(text.lowercase())) {
            finishWith("Anytime, sir.")
            return
        }
        val cmd = CommandParser.parse(text)
        if (cmd !is Command.Unknown) {
            handle(executor.execute(cmd))
            return
        }
        if (!prefs.isAllowed(Capability.AI) || prefs.groqKey.isBlank()) {
            finishWith("I'm afraid I can't do that yet, sir.")
            return
        }
        lifecycleScope.launch {
            val aiCmd = try {
                GroqBrain.interpret(prefs.groqKey, prefs.groqModel, text, history)
            } catch (e: Exception) {
                null
            }
            if (isFinishing || isDestroyed) return@launch
            when (aiCmd) {
                null -> finishWith("I couldn't reach my AI brain, sir. Check the internet and the Groq key.")
                is Command.Unknown -> finishWith("I'm afraid I can't do that yet, sir.")
                is Command.Say -> {
                    if (!prefs.isAllowed(Capability.AI)) {
                        handle(executor.execute(aiCmd))
                    } else {
                        history += "user" to text
                        history += "assistant" to aiCmd.text
                        converse(aiCmd.text)
                    }
                }
                else -> handle(executor.execute(aiCmd))
            }
        }
    }

    /** Speak an AI answer, then keep listening for a follow-up question. */
    private fun converse(text: String) {
        stopRecognizer()
        reply = text
        phase = Phase.SPEAKING
        speaker.say(text) {
            followUp = true
            missedOnce = true
            startListening()
        }
    }

    private fun handle(o: Outcome) {
        when (o) {
            is Outcome.Done -> finishWith(o.speech, o.closeAfter, o.after, keepListening = true)
            is Outcome.NeedsConfirm -> {
                pendingConfirm = o.action
                confirmQuestion = o.question
                reply = o.question
                phase = Phase.SPEAKING
                speaker.say("${o.question} Say yes or no.") { startListening(confirm = true) }
            }
            is Outcome.NeedsPermission -> {
                pendingRetry = o.retry
                reply = o.reason
                phase = Phase.SPEAKING
                speaker.say(o.reason)
                actionPermissions.launch(o.permissions)
            }
        }
    }

    private fun onConfirmAnswer(text: String) {
        val t = text.lowercase()
        when {
            NO.containsMatchIn(t) -> confirmNo()
            YES.containsMatchIn(t) -> confirmYes()
            else -> {
                pendingConfirm = null
                confirmQuestion = null
                finishWith("I wasn't sure, so I didn't do it, sir.")
            }
        }
    }

    fun confirmYes() {
        val action = pendingConfirm ?: return
        pendingConfirm = null
        confirmQuestion = null
        stopRecognizer()
        handle(action())
    }

    fun confirmNo() {
        pendingConfirm = null
        confirmQuestion = null
        stopRecognizer()
        finishWith("Very well, cancelled.")
    }

    /**
     * Speak [text], run [after]. Then:
     *  • if another app was opened (or a call started) → step aside; the background listener stays active 10 min
     *  • if [keepListening] → keep listening for your next command right here
     *  • otherwise close.
     */
    private fun finishWith(text: String, close: Boolean = true, after: (() -> Unit)? = null, keepListening: Boolean = false) {
        stopRecognizer()
        reply = text
        phase = Phase.SPEAKING
        speaker.say(text) {
            after?.invoke()
            when {
                awaitingUnlock -> { phase = Phase.DONE }
                launchedApp || after != null -> { phase = Phase.DONE; handler.postDelayed({ if (!isFinishing) finish() }, 300) }
                keepListening && close -> { followUp = true; missedOnce = true; startListening() }
                close -> { phase = Phase.DONE; handler.postDelayed({ if (!isFinishing) finish() }, 500) }
                else -> { phase = Phase.DONE }
            }
        }
    }

    private fun closeQuietly() {
        phase = Phase.DONE
        handler.postDelayed({ if (!isFinishing) finish() }, 400)
    }

    // ---------------- Lifecycle ----------------

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    override fun onDestroy() {
        isAlive = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        if (::speaker.isInitialized) speaker.stop()
        WakeWordService.resume(this)
        super.onDestroy()
    }
}
