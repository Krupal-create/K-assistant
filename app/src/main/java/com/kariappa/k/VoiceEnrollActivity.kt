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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Train my voice": say "Hey K" 5 times; K saves your voice fingerprint. */
class VoiceEnrollActivity : ComponentActivity() {

    companion object {
        private const val SAMPLES = 5
    }

    private var mic: MicLoop? = null
    private val samples = mutableListOf<FloatArray>()

    private var count by mutableIntStateOf(0)
    private var status by mutableStateOf("Getting ready…")
    private var hint by mutableStateOf("")
    private var level by mutableFloatStateOf(0f)
    private var done by mutableStateOf(false)
    private var listening by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WakeWordService.pause(this)
        setContent { KTheme { Screen() } }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "Allow the microphone in K first."
            return
        }
        lifecycleScope.launch {
            try {
                if (!VoskModels.isReady(this@VoiceEnrollActivity) || !VoskModels.speakerReady(this@VoiceEnrollActivity)) {
                    status = "Downloading the voice models…"
                    VoskModels.download(applicationContext) { status = "Downloading the voice models… $it%" }
                }
                val model = withContext(Dispatchers.IO) { VoskHolder.get(this@VoiceEnrollActivity) }
                val spk = withContext(Dispatchers.IO) { VoskHolder.speaker(this@VoiceEnrollActivity) }
                if (spk == null) {
                    status = "The voice-fingerprint model couldn't be loaded. Check the internet and try again."
                    return@launch
                }
                startMic(model, spk)
            } catch (e: Throwable) {
                status = "Couldn't prepare Voice ID: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private fun startMic(model: org.vosk.Model, spk: org.vosk.SpeakerModel) {
        mic?.stop()
        mic = MicLoop(model, WakeWordService.GRAMMAR, KPrefs(this).micBoost, object : MicLoop.Listener {
            override fun onLevel(level: Float) { this@VoiceEnrollActivity.level = level }
            override fun onResult(text: String) {}
            override fun onSpeech(text: String, voice: FloatArray?) {
                if (done) return
                if (!VoiceId.WAKE.containsMatchIn(text)) {
                    hint = "I didn't hear “Hey K”. Try again."
                    return
                }
                if (voice == null) {
                    hint = "Too short. Say it a little slower: “Hey… K”."
                    return
                }
                samples += voice
                count = samples.size
                buzz()
                if (count >= SAMPLES) finishEnrollment() else hint = "Got it. ${SAMPLES - count} more."
            }
            override fun onError(message: String) {
                status = "Microphone problem: $message"
                listening = false
            }
        }, spk).also { it.start() }
        listening = true
        status = "Say “Hey K”"
        hint = "Speak normally, the way you usually will."
    }

    private fun finishEnrollment() {
        mic?.stop()
        mic = null
        listening = false
        val profile = VoiceId.average(samples)
        // Fair preview of real-life scores: how well each sample matches the OTHER four.
        val sims = samples.indices.map { i ->
            VoiceId.cosine(samples[i], VoiceId.average(samples.filterIndexed { j, _ -> j != i }))
        }
        val prefs = KPrefs(this)
        prefs.voiceProfile = profile
        prefs.voiceConsistency = sims.average().toFloat()
        prefs.voiceThreshold = (sims.min() - 0.10f).coerceIn(0.25f, 0.65f)
        prefs.voiceLock = true
        done = true
        status = "Voice saved, Sir"
        hint = "K will now wake only for your voice, and voice unlock will only work for you."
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
                Text("Train my voice", color = White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Say “Hey K” $SAMPLES times so K learns your voice.", color = Muted, textAlign = TextAlign.Center)
                JarvisOrb(
                    mode = if (done) OrbMode.IDLE else if (listening) OrbMode.LISTENING else OrbMode.THINKING,
                    level = level,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(SAMPLES) { i ->
                        Box(Modifier.size(14.dp).clip(CircleShape).background(if (i < count) Orange else Panel2))
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text(status, color = Orange, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(hint, color = White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
                Spacer(Modifier.height(28.dp))
                if (done) {
                    Button(
                        onClick = { finish() },
                        colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                        shape = RoundedCornerShape(50),
                    ) { Text("Done", fontWeight = FontWeight.Bold) }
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
