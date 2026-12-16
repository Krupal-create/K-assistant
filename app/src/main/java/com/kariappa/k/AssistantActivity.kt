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
 * K's popup. Greets you, listens (Google speech-to-text, Indian English),
 * understands (offline rules → AI fallback), confirms calls/SMS by voice,
 * acts, replies, closes.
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
        private val GREETINGS = listOf("Yes, sir?", "Yes?", "Go ahead, sir.")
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
    /** Kept for ActionExecutor; the popup closes after every action anyway. */
    var launchedApp = false

    private lateinit var prefs: KPrefs
    private lateinit var speaker: Speaker
    private lateinit var executor: ActionExecutor
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())

    private var listeningActive = false
    private var confirming = false
    private var pendingConfirm: (() -> Outcome)? = null
    private var pendingRetry: (() -> Outcome)? = null
    private var missedOnce = false
    private var busyRetries = 0
    private var listenStartedAt = 0L
    private var createdAt = 0L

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
        WakeWordService.pause(this) // free the mic for Google's recognizer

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
        pendingConfirm = null
        confirmQuestion = null
        missedOnce = false
        start(intent)
    }

    /** Run a command the background listener already heard, or greet and listen. */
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
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        })
        // Safety net: if the recognizer silently hangs, start it again.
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

    /** Tap on the popup = talk again. */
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
            val alts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            // Several guesses: prefer the one that is a real command (more precise than always taking the first).
            val text = if (confirming) alts.firstOrNull().orEmpty() else CommandParser.best(alts)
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
        // ERROR_CLIENT belongs to the session we just cancelled. Ignoring it keeps the new
        // session's result from being thrown away.
        if (error == SpeechRecognizer.ERROR_CLIENT) return
        if (!listeningActive) return
        listeningActive = false
        level = 0f
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> when {
                confirming -> finishWith("Alright, I'll leave it.")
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
                else finishWith("The microphone is busy right now. (error 8)")
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> finishWith("I need microphone access, sir. (error 9)")
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                finishWith("I need internet for speech, sir. (error $error)")
            SpeechRecognizer.ERROR_AUDIO -> finishWith("The microphone isn't working. (error 3)")
            else -> finishWith("Speech recognition failed. (error $error)")
        }
    }

    // ---------------- Understanding & acting ----------------

    private fun onCommand(text: String) {
        phase = Phase.THINKING
        reply = ""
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
                GroqBrain.interpret(prefs.groqKey, prefs.groqModel, text)
            } catch (e: Exception) {
                null
            }
            if (isFinishing || isDestroyed) return@launch
            when (aiCmd) {
                null -> finishWith("I couldn't reach my AI brain, sir. Check the internet and the Groq key.")
                is Command.Unknown -> finishWith("I'm afraid I can't do that yet, sir.")
                else -> handle(executor.execute(aiCmd))
            }
        }
    }

    private fun handle(o: Outcome) {
        when (o) {
            is Outcome.Done -> finishWith(o.speech, o.closeAfter, o.after)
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

    /** Speak [text], run [after], then close (unless waiting for you to unlock). */
    private fun finishWith(text: String, close: Boolean = true, after: (() -> Unit)? = null) {
        stopRecognizer()
        reply = text
        phase = Phase.SPEAKING
        speaker.say(text) {
            phase = Phase.DONE
            after?.invoke()
            if (close && !awaitingUnlock) handler.postDelayed({ if (!isFinishing) finish() }, 600)
        }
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
