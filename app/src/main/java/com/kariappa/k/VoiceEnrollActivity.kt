package com.kariappa.k

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Voice ID training: say "Hey K" 6 times. Each sample is captured exactly the way
 * the listener captures it later, so real-life scores match training.
 * Afterwards (or from settings) a live test shows ✓ / ✗ with the score.
 */
class VoiceEnrollActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TEST = "test"
        private const val SAMPLES = 6
    }

    private enum class Mode { PREPARING, TRAINING, TESTING }

    private var mic: MicLoop? = null
    private val samples = mutableListOf<FloatArray>()
    private var capturing = false
    private var lastCapture = 0L

    private var mode by mutableStateOf(Mode.PREPARING)
    private var count by mutableIntStateOf(0)
    private var status by mutableStateOf("Getting ready…")
    private var hint by mutableStateOf("")
    private var level by mutableFloatStateOf(0f)
    private var testResult by mutableStateOf("")
    private var testOk by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WakeWordService.pause(this)
        setContent { KTheme { Screen() } }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "Allow the microphone in K first."
            return
        }
        val testOnly = intent.getBooleanExtra(EXTRA_TEST, false) && KPrefs(this).voiceTrained
        lifecycleScope.launch {
            try {
                if (!VoskModels.isReady(this@VoiceEnrollActivity) || !VoskModels.speakerReady(this@VoiceEnrollActivity)) {
                    status = "Downloading the voice models…"
                    VoskModels.download(applicationContext) { status = "Downloading the voice models… $it%" }
                }
                val ok = withContext(Dispatchers.IO) {
                    VoskHolder.get(this@VoiceEnrollActivity)
                    VoskHolder.speaker(this@VoiceEnrollActivity) != null
                }
                if (!ok) {
                    status = "The voice-fingerprint model couldn't be loaded. Check the internet and try again."
                    return@launch
                }
                startMic()
                if (testOnly) startTest() else startTraining()
            } catch (e: Throwable) {
                status = "Couldn't prepare Voice ID: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private fun startTraining() {
        samples.clear()
        count = 0
        mode = Mode.TRAINING
        status = "Say “Hey K”"
        hint = "Speak normally, the way you'll use it. Pause a second between each one."
    }

    private fun startTest() {
        mode = Mode.TESTING
        status = "Now test it: say “Hey K”"
        hint = "Try a few times, from different distances."
        testResult = ""
    }

    private fun startMic() {
        mic?.stop()
        val model = VoskHolder.get(this)
        mic = MicLoop(model, WakeWordService.GRAMMAR, KPrefs(this).micBoost, object : MicLoop.Listener {
            override fun onLevel(level: Float) { this@VoiceEnrollActivity.level = level }
            override fun onPartial(text: String) { if (VoiceId.WAKE.containsMatchIn(text)) capture() }
            override fun onResult(text: String) { if (VoiceId.WAKE.containsMatchIn(text)) capture() }
            override fun onError(message: String) { status = "Microphone problem: $message" }
        }).also { it.start() }
    }

    /** "Hey K" detected: take the fingerprint exactly like the listener does. */
    private fun capture() {
        val now = SystemClock.elapsedRealtime()
        if (capturing || now - lastCapture < 1500 || mode == Mode.PREPARING) return
        capturing = true
        lastCapture = now
        lifecycleScope.launch {
            delay(VoicePrint.CAPTURE_DELAY_MS)
            val audio = mic?.snapshot(VoicePrint.WINDOW_MS)
            val voice = audio?.let { withContext(Dispatchers.Default) { VoicePrint.fingerprint(this@VoiceEnrollActivity, it) } }
            capturing = false
            lastCapture = SystemClock.elapsedRealtime()
            if (voice == null) {
                hint = "I couldn't hear that clearly. Say “Hey K” again, a little louder."
                return@launch
            }
            if (mode == Mode.TESTING) onTest(voice) else onSample(voice)
        }
    }

    private fun onSample(voice: FloatArray) {
        // Reject a sample that sounds clearly different (background voice, noise, cough).
        if (samples.size >= 3) {
            val s = VoicePrint.score(voice, samples)
            if (s < 0.20f) {
                hint = String.format(Locale.ENGLISH, "That one sounded different (%.2f). Please say it again.", s)
                return
            }
        }
        samples += voice
        count = samples.size
        buzz()
        if (count >= SAMPLES) save() else hint = "Got it. ${SAMPLES - count} more."
    }

    private fun save() {
        // Fair preview of real-life scores: how each sample matches the OTHER samples.
        val loo = samples.indices.map { i -> VoicePrint.score(samples[i], samples.filterIndexed { j, _ -> j != i }) }
        val prefs = KPrefs(this)
        prefs.voiceSamples = samples.toList()
        prefs.voiceBaseCount = samples.size
        prefs.voiceProfile = VoiceId.average(samples)
        prefs.voiceConsistency = loo.average().toFloat()
        prefs.voiceThreshold = (loo.min() - 0.12f).coerceIn(0.20f, 0.55f)
        prefs.voiceLock = true
        status = "Voice saved, Sir"
        hint = ""
        startTest()
    }

    private fun onTest(voice: FloatArray) {
        val prefs = KPrefs(this)
        val score = VoicePrint.score(voice, prefs.voiceSamples)
        testOk = score >= prefs.voiceThreshold
        buzz()
        testResult = if (testOk) String.format(Locale.ENGLISH, "✓ Recognised you (%.2f)", score)
        else String.format(Locale.ENGLISH, "✗ Not recognised (%.2f, needs %.2f)", score, prefs.voiceThreshold)
        hint = if (testOk) "Say it again, or tap Done." else "If this was you, tap “Accept my voice at this level”."
    }

    /** Lowers strictness to just below the last test score (only offered after a failed test by you). */
    private fun acceptLast() {
        val prefs = KPrefs(this)
        val m = Regex("""\(([0-9.]+)""").find(testResult)?.groupValues?.get(1)?.toFloatOrNull() ?: return
        prefs.voiceThreshold = (m - 0.05f).coerceIn(0.15f, 0.80f)
        testResult = String.format(Locale.ENGLISH, "Strictness set to %.2f. Test again.", prefs.voiceThreshold)
        testOk = true
    }

    private fun buzz() {
        runCatching {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    @Composable
    private fun Screen() {
        Box(Modifier.fillMaxSize().background(Black).safeDrawingPadding()) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    if (mode == Mode.TESTING) "Test my voice" else "Train my voice",
                    color = White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (mode == Mode.TESTING) "K checks whether it's you."
                    else "Say “Hey K” $SAMPLES times so K learns your voice. A quiet room works best.",
                    color = Muted, textAlign = TextAlign.Center,
                )
                JarvisOrb(
                    mode = if (mode == Mode.PREPARING) OrbMode.THINKING else OrbMode.LISTENING,
                    level = level,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1.1f),
                )
                if (mode == Mode.TRAINING) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(SAMPLES) { i ->
                            Box(Modifier.size(14.dp).clip(CircleShape).background(if (i < count) Orange else Panel2))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Text(status, color = Orange, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                if (testResult.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        testResult, color = if (testOk) White else Orange, fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(hint, color = White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
                Spacer(Modifier.height(24.dp))
                if (mode == Mode.TESTING) {
                    if (!testOk && testResult.startsWith("✗")) {
                        OutlinedButton(onClick = { acceptLast() }, shape = RoundedCornerShape(50)) {
                            Text("Accept my voice at this level", color = White)
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { startTraining(); testResult = "" }, shape = RoundedCornerShape(50)) {
                            Text("Retrain", color = White)
                        }
                        Button(
                            onClick = { finish() },
                            colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                            shape = RoundedCornerShape(50),
                        ) { Text("Done", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        mic?.stop()
        mic = null
        WakeWordService.resume(this)
        super.onDestroy()
    }
}
