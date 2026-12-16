package com.kariappa.k

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService

/**
 * "Train my voice": you say "Hey K" 5 times; K stores the average voice
 * fingerprint and later only wakes up for a voice that matches it.
 */
class VoiceEnrollActivity : ComponentActivity(), RecognitionListener {

    private var model: Model? = null
    private var speakerModel: SpeakerModel? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private val samples = mutableListOf<FloatArray>()

    private var count by mutableIntStateOf(0)
    private var status by mutableStateOf("Loading voice models…")
    private var hint by mutableStateOf("")
    private var done by mutableStateOf(false)
    private var listening by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WakeWordService.pause(this)
        setContent { KTheme { Screen() } }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "Allow the microphone in K's Set up first."
            return
        }
        if (!VoskModels.isReady(this)) {
            status = "Download the voice models in K's Set up first."
            return
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    model = Model(VoskModels.path(this@VoiceEnrollActivity))
                    speakerModel = SpeakerModel(VoskModels.speakerPath(this@VoiceEnrollActivity))
                }
                startMic()
            } catch (e: Exception) {
                status = "Couldn't load the voice models. Try downloading them again."
            }
        }
    }

    private fun startMic() {
        val m = model ?: return
        val spk = speakerModel ?: return
        stopMic()
        val rec = Recognizer(m, 16000f, WakeWordService.GRAMMAR).apply { setSpeakerModel(spk) }
        recognizer = rec
        speech = SpeechService(rec, 16000f).also { it.startListening(this) }
        listening = true
        status = "Say “Hey K”"
        hint = "Speak normally, about an arm's length from the phone."
    }

    private fun stopMic() {
        speech?.let { it.stop(); it.shutdown() }
        speech = null
        recognizer?.close()
        recognizer = null
        listening = false
    }

    override fun onPartialResult(hypothesis: String?) {}
    override fun onFinalResult(hypothesis: String?) {}
    override fun onTimeout() = startMic()
    override fun onError(exception: Exception?) {
        status = "Microphone error. Tap Retry."
        stopMic()
    }

    override fun onResult(hypothesis: String?) {
        if (done) return
        val text = VoiceId.text(hypothesis)
        if (text.isBlank()) return
        if (!VoiceId.WAKE.containsMatchIn(text)) {
            hint = "I didn't hear “Hey K”. Try again."
            return
        }
        val vec = VoiceId.speakerVector(hypothesis)
        if (vec == null) {
            hint = "Too short. Say it a little slower: “Hey… K”."
            return
        }
        samples += vec
        count = samples.size
        buzz()
        if (count >= KPrefs.ENROLL_SAMPLES) finishEnrollment()
        else hint = "Got it. ${KPrefs.ENROLL_SAMPLES - count} more."
    }

    private fun finishEnrollment() {
        stopMic()
        val profile = VoiceId.average(samples)
        // Leave-one-out: how well does each sample match the OTHER four? This is a fair
        // preview of real-life scores, so the threshold isn't set too strict.
        val sims = samples.indices.map { i ->
            VoiceId.cosine(samples[i], VoiceId.average(samples.filterIndexed { j, _ -> j != i }))
        }
        val consistency = sims.average().toFloat()
        val prefs = KPrefs(this)
        prefs.voiceProfile = profile
        prefs.voiceConsistency = consistency
        prefs.voiceLock = true
        // Accept anything a bit below your weakest sample; never too loose or too strict.
        prefs.voiceThreshold = (sims.min() - 0.10f).coerceIn(0.25f, 0.65f)
        done = true
        status = "Voice saved"
        hint = "K will now wake only for your voice. Consistency: ${"%.2f".format(consistency)}. " +
            "If it ignores you sometimes, lower the strictness in settings."
    }

    private fun buzz() {
        runCatching {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        Box(Modifier.fillMaxSize().background(Black).safeDrawingPadding()) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Train my voice", color = White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Say “Hey K” ${KPrefs.ENROLL_SAMPLES} times so K learns your voice.",
                    color = Muted, textAlign = TextAlign.Center,
                )
                JarvisOrb(
                    mode = if (done) OrbMode.IDLE else if (listening) OrbMode.LISTENING else OrbMode.THINKING,
                    level = if (listening) 0.25f else 0f,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(KPrefs.ENROLL_SAMPLES) { i ->
                        Box(
                            Modifier.size(14.dp).clip(CircleShape)
                                .background(if (i < count) Orange else Panel2)
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text(status, color = Orange, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(hint, color = White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
                Spacer(Modifier.height(28.dp))
                if (done) {
                    Button(
                        onClick = { finish() },
                        colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                        shape = RoundedCornerShape(50),
                    ) { Text("Done", fontWeight = FontWeight.Bold) }
                } else if (!listening && model != null) {
                    Button(
                        onClick = { startMic() },
                        colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                        shape = RoundedCornerShape(50),
                    ) { Text("Retry") }
                }
            }
        }
    }

    override fun onDestroy() {
        stopMic()
        model?.close()
        speakerModel?.close()
        WakeWordService.resume(this)
        super.onDestroy()
    }
}
