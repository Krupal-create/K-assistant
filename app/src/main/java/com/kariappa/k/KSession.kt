package com.kariappa.k

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One conversation with K. Runs inside the listener service, so it keeps going
 * while you use other apps: listen → understand → act → reply → listen again,
 * until you say "bye" / close the panel, or 10 minutes pass without you speaking.
 */
class KSession(private val ctx: Context, private val onEnded: () -> Unit) {

    companion object {
        private const val IDLE_MS = 10 * 60 * 1000L
        private const val MAX_STEPS = 8
        private val NO = Regex("""\b(?:no|nope|nah|cancel|stop|don't|do not|wait|beda|illa|nahi|change)\b""")
        private val YES = Regex("""\b(?:yes|yeah|yep|yup|ya|haan|han|howdu|sure|ok|okay|do it|go ahead|send|call|confirm|correct|open)\b""")
        private val GOODBYE = Regex("""^(?:goodbye|bye|bye k|bye bye|close|close k|stop listening|go to sleep|sleep|that's all|that is all|thank you k|thanks k|dismiss|exit|go away)$""")
        private val GREETINGS = listOf("Yes, Sir?", "At your service, Sir.", "Go ahead, Sir.")
    }

    private val prefs = KPrefs(ctx)
    private val speaker = Speaker.shared(ctx)
    private val exec = ActionExecutor(ctx, prefs)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var google: SpeechRecognizer? = null
    private var googleListening = false
    private var googleFailures = 0
    private var useGoogle = true
    private var offlineMic: MicLoop? = null
    private var listenToken = 0

    private var confirming = false
    private var pendingConfirm: (() -> Outcome)? = null
    private var pendingRetry: (() -> Outcome)? = null
    private var pendingEmail: Command.ComposeEmail? = null
    private val history = mutableListOf<Pair<String, String>>()
    private var agentGoal: String? = null
    private var agentSteps = 0
    private var lastHeardAt = 0L
    private var ended = false

    /** True if this conversation was started by YOUR verified voice ("Hey K" + Voice ID). */
    var voiceVerified = false

    // ---------------- Start / end ----------------

    fun begin(text: String?) {
        KBus.session = this
        lastHeardAt = SystemClock.elapsedRealtime()
        KState.heard = ""
        KState.reply = ""
        KState.confirm = null
        KState.note = if (online()) "" else "Offline: basic commands only"
        scheduleIdleCheck()
        if (!text.isNullOrBlank()) {
            KState.heard = text
            handle(listOf(text))
        } else {
            speak(GREETINGS.random()) { listen() }
        }
    }

    fun end() {
        if (ended) return
        ended = true
        stopListening()
        speaker.stop()
        main.removeCallbacksAndMessages(null)
        scope.cancel()
        runCatching { google?.destroy() }
        google = null
        KState.phase = KState.Phase.IDLE
        KState.confirm = null
        KState.level = 0f
        if (KBus.session === this) KBus.session = null
        onEnded()
    }

    private fun scheduleIdleCheck() {
        main.postDelayed({
            if (ended) return@postDelayed
            if (SystemClock.elapsedRealtime() - lastHeardAt > IDLE_MS) {
                speak("I'll be here when you need me, Sir.") { end() }
            } else scheduleIdleCheck()
        }, 30_000)
    }

    /** True if the phone has internet. Never crashes: if Android won't say, assume online. */
    private fun online(): Boolean = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return@runCatching true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    // ---------------- Speaking ----------------

    private fun speak(text: String, then: () -> Unit) {
        if (ended) return
        stopListening()
        KState.phase = KState.Phase.SPEAKING
        if (text.isNotBlank()) KState.reply = text
        speaker.say(text) { if (!ended) then() }
    }

    /** Short status from an on-screen action. Problems are spoken; successes just shown. */
    fun notify(message: String) {
        if (ended || message.isBlank()) return
        KState.note = message
        val problem = listOf("couldn't", "can't", "didn't", "turn on", "isn't", "no text box", "only see")
            .any { message.contains(it, ignoreCase = true) }
        if (problem) speak(message) { listen() }
    }

    // ---------------- Listening ----------------

    fun listen(confirm: Boolean = false) {
        if (ended) return
        confirming = confirm
        stopListening()
        KState.phase = if (confirm) KState.Phase.CONFIRM else KState.Phase.LISTENING
        if (online() && useGoogle && SpeechRecognizer.isRecognitionAvailable(ctx)) startGoogle() else startOffline()
    }

    /** Tap on the sphere. */
    fun talkAgain() {
        lastHeardAt = SystemClock.elapsedRealtime()
        listen(confirm = pendingConfirm != null)
    }

    private fun stopListening() {
        listenToken++
        if (googleListening) {
            googleListening = false
            runCatching { google?.cancel() }
        }
        offlineMic?.stop()
        offlineMic = null
        KState.level = 0f
    }

    private fun startGoogle() {
        val r = google ?: SpeechRecognizer.createSpeechRecognizer(ctx).also {
            it.setRecognitionListener(googleListener)
            google = it
        }
        googleListening = true
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        })
    }

    private val googleListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) { KState.level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { KState.level = 0f }
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { KState.heard = it }
        }

        override fun onResults(results: Bundle?) {
            if (!googleListening) return
            googleListening = false
            googleFailures = 0
            val alts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
            if (alts.isEmpty()) listen(confirming) else heard(alts)
        }

        override fun onError(error: Int) {
            if (!googleListening) return // from a session we cancelled ourselves
            googleListening = false
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listen(confirming)
                SpeechRecognizer.ERROR_CLIENT -> main.postDelayed({ if (!ended) listen(confirming) }, 300)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> main.postDelayed({ if (!ended) listen(confirming) }, 700)
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER, 11 -> {
                    KState.note = "Weak internet: listening offline"
                    startOffline()
                }
                else -> {
                    if (++googleFailures >= 2) {
                        useGoogle = false
                        KState.note = "Google speech isn't allowed to listen here (error $error), so I'm listening offline"
                    }
                    main.postDelayed({ if (!ended) listen(confirming) }, 400)
                }
            }
        }
    }

    /** Offline listening with Vosk (no internet needed). */
    private fun startOffline() {
        val token = ++listenToken
        KState.phase = if (confirming) KState.Phase.CONFIRM else KState.Phase.LISTENING
        scope.launch {
            val model = withContext(Dispatchers.IO) { runCatching { VoskHolder.get(ctx) }.getOrNull() }
            if (ended || token != listenToken) return@launch
            if (model == null) {
                speak("I can't listen without internet because the offline voice model isn't downloaded, Sir.") { end() }
                return@launch
            }
            offlineMic = MicLoop(model, null, prefs.micBoost, object : MicLoop.Listener {
                override fun onPartial(text: String) { KState.heard = text }
                override fun onLevel(level: Float) { KState.level = level }
                override fun onResult(text: String) {
                    if (token != listenToken) return
                    offlineMic?.stop()
                    offlineMic = null
                    heard(listOf(text))
                }
                override fun onError(message: String) { KState.note = message }
            }).also { it.start() }
        }
    }

    private fun heard(alternatives: List<String>) {
        lastHeardAt = SystemClock.elapsedRealtime()
        if (confirming) onConfirmAnswer(alternatives.first()) else handle(alternatives)
    }

    // ---------------- Understanding ----------------

    private fun handle(alternatives: List<String>) {
        val raw = CommandParser.best(alternatives).trim()
        KState.heard = raw
        KState.note = ""
        if (raw.isBlank()) { listen(); return }
        if (GOODBYE.matches(raw.lowercase().trim().trimEnd('.', '!'))) {
            speak("Goodbye, Sir.") { end() }
            return
        }
        if (CommandParser.normalize(raw).isBlank()) { // just "Hey K"
            speak("Yes, Sir?") { listen() }
            return
        }
        val parsed = CommandParser.parse(raw)
        if (parsed is Command.Unknown) {
            aiTurn(raw)
        } else {
            agentGoal = null
            agentSteps = 0
            run(exec.execute(ScreenControl.forContext(ctx, parsed)))
        }
    }

    private fun aiTurn(text: String) {
        if (!online()) {
            speak("I'm offline right now, Sir, so my AI brain isn't available. I can still call, message, open apps and control your phone.") { listen() }
            return
        }
        if (prefs.groqKey.isBlank()) {
            speak("My AI brain isn't set up yet, Sir. Please add an API key in K's settings.") { listen() }
            return
        }
        if (!prefs.isAllowed(Capability.AI)) {
            speak("The AI brain is switched off in K's settings, Sir.") { listen() }
            return
        }
        stopListening()
        KState.phase = KState.Phase.THINKING
        val screen = ScreenControl.screenSummary(ctx)
        scope.launch {
            val reply = try {
                GroqBrain.ask(ctx, text, history, screen)
            } catch (e: AiException) {
                speak(e.reason) { listen() }
                return@launch
            } catch (e: Exception) {
                speak("My AI brain hit a problem, Sir: ${e.message ?: e.javaClass.simpleName}.") { listen() }
                return@launch
            }
            if (ended) return@launch
            history += "user" to text
            onAi(text, reply)
        }
    }

    private fun onAi(text: String, r: AiReply) {
        when (r) {
            is AiReply.Answer -> {
                history += "assistant" to r.text
                endTask()
                speak(r.text) { listen() }
            }
            is AiReply.Ask -> {
                history += "assistant" to r.question
                speak(r.question) { listen() }
            }
            is AiReply.Email -> {
                history += "assistant" to "Email draft. To: ${r.to}. Subject: ${r.subject}. Body: ${r.body}"
                val email = Command.ComposeEmail(r.to, r.subject, r.body)
                pendingEmail = email
                KState.reply = "Subject: ${r.subject}\n\n${r.body}"
                pendingConfirm = { exec.execute(email) }
                KState.confirm = "Open it in Gmail?"
                KState.phase = KState.Phase.SPEAKING
                stopListening()
                speaker.say("Here's your email, Sir. Subject: ${r.subject}. ${r.body}. Shall I open it in Gmail? Say yes, or tell me what to change.") {
                    if (!ended) listen(confirm = true)
                }
            }
            is AiReply.Do -> {
                history += "assistant" to r.reply.ifBlank { "Done." }
                endTask()
                val outcome = exec.execute(ScreenControl.forContext(ctx, r.command))
                if (outcome is Outcome.Done && outcome.speech.isBlank() && r.reply.isNotBlank()) {
                    run(outcome.copy(speech = r.reply))
                } else run(outcome)
            }
            is AiReply.Step -> {
                history += "assistant" to "Step: ${r.command}"
                if (agentGoal == null) agentGoal = text
                if (!ScreenControl.enabled) {
                    speak("To work inside apps I need Accessibility access, Sir.") { ScreenControl.openAccessibilitySettings(ctx); listen() }
                    return
                }
                if (++agentSteps > MAX_STEPS) {
                    endTask()
                    speak("I've done what I can on this screen, Sir.") { listen() }
                    return
                }
                if (r.confirm || ScreenControl.isDestructive(r.command)) {
                    // Deleting / removing / clearing… always ask first.
                    val question = r.reply.ifBlank { "This can't easily be undone. Shall I go ahead, Sir?" }
                    pendingConfirm = { runStep(r.command, null); Outcome.Done("") }
                    KState.confirm = question
                    speak("$question Say yes or no.") { listen(confirm = true) }
                    return
                }
                runStep(r.command, r.reply)
            }
            is AiReply.Finished -> {
                history += "assistant" to r.reply
                endTask()
                speak(r.reply) { listen() }
            }
        }
    }

    /** Does one on-screen step, then asks the AI for the next one. */
    private fun runStep(command: Command, reply: String?) {
        if (!reply.isNullOrBlank()) KState.reply = reply
        stopListening()
        KState.phase = KState.Phase.THINKING
        ScreenControl.perform(ctx, command, 100) { msg ->
            // Give the app a moment to update, then ask the AI for the next step.
            main.postDelayed({
                if (!ended && agentGoal != null) {
                    aiTurn("STEP DONE: $msg. Continue the task: $agentGoal. If it is complete, reply with action \"done\".")
                }
            }, 1300)
        }
    }

    private fun endTask() {
        agentGoal = null
        agentSteps = 0
    }

    // ---------------- Acting ----------------

    private fun run(o: Outcome) {
        when (o) {
            is Outcome.Done -> speak(o.speech) {
                o.after?.invoke()
                if (o.endSession) main.postDelayed({ end() }, 300) else listen()
            }
            is Outcome.NeedsConfirm -> {
                pendingConfirm = o.action
                KState.confirm = o.question
                speak("${o.question} Say yes or no.") { listen(confirm = true) }
            }
            is Outcome.NeedsPermission -> {
                pendingRetry = o.retry
                speak(o.reason) {
                    runCatching {
                        ctx.startActivity(
                            Intent(ctx, PermissionActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra(PermissionActivity.EXTRA_PERMS, o.permissions)
                        )
                    }
                }
            }
        }
    }

    fun onPermissionResult(granted: Boolean) {
        val retry = pendingRetry
        pendingRetry = null
        if (granted && retry != null) run(retry())
        else speak("I can't do that without that permission, Sir.") { listen() }
    }

    // ---------------- Yes / no ----------------

    private fun onConfirmAnswer(text: String) {
        val t = text.lowercase()
        when {
            NO.containsMatchIn(t) -> confirmNo(text)
            YES.containsMatchIn(t) -> confirmYes()
            pendingEmail != null -> { // e.g. "make it shorter" — treat as an edit request
                clearConfirm()
                aiTurn(text)
            }
            else -> speak("Please say yes or no, Sir.") { listen(confirm = true) }
        }
    }

    fun confirmYes() {
        val action = pendingConfirm ?: return
        clearConfirm()
        run(action())
    }

    fun confirmNo(said: String = "") {
        val wasEmail = pendingEmail != null
        clearConfirm()
        endTask()
        if (wasEmail) speak("Of course. What would you like to change, Sir?") { listen() }
        else speak("Very well, cancelled.") { listen() }
    }

    private fun clearConfirm() {
        pendingConfirm = null
        pendingEmail = null
        KState.confirm = null
    }
}
