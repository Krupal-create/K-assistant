package com.kariappa.k

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vosk.Model
import org.vosk.Recognizer
import kotlin.math.sqrt

/**
 * Diagnostics: shows the mic level, what the offline detector hears (both the
 * full transcript and the "Hey K" detector), and whether "Hey K" was detected.
 */
class WakeTestActivity : ComponentActivity() {

    private val main = Handler(Looper.getMainLooper())
    private var model: Model? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    private var status by mutableStateOf("Loading the voice model…")
    private var level by mutableFloatStateOf(0f)
    private var fullText by mutableStateOf("")
    private var wakeText by mutableStateOf("")
    private var detections by mutableIntStateOf(0)
    private var lastDetect by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WakeWordService.pause(this)
        setContent { KTheme { Screen() } }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "❌ Microphone permission is missing. Go back → Set up → Allow."
            return
        }
        if (!VoskModels.isReady(this)) {
            status = "❌ The voice model isn't downloaded. Go back → Set up → Download."
            return
        }
        lifecycleScope.launch {
            try {
                model = withContext(Dispatchers.IO) { Model(VoskModels.path(this@WakeTestActivity)) }
                status = "Say “Hey K” a few times"
                startMic()
            } catch (e: Throwable) {
                status = "❌ Couldn't load the voice model: ${e.javaClass.simpleName} ${e.message.orEmpty()}"
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMic() {
        val m = model ?: return
        running = true
        thread = Thread {
            var rec: AudioRecord? = null
            var full: Recognizer? = null
            var wake: Recognizer? = null
            try {
                val fullRec = Recognizer(m, 16000f).also { full = it }
                val wakeRec = Recognizer(m, 16000f, WakeWordService.GRAMMAR).also { wake = it }
                val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val mic = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2,
                ).also { rec = it }
                if (mic.state != AudioRecord.STATE_INITIALIZED) {
                    main.post { status = "❌ The microphone couldn't be opened. Another app may be using it." }
                    return@Thread
                }
                mic.startRecording()
                val buf = ShortArray(2048)
                while (running) {
                    val n = mic.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    var sum = 0.0
                    for (i in 0 until n) sum += buf[i] * buf[i].toDouble()
                    val rms = sqrt(sum / n)
                    val lvl = (rms / 3000.0).coerceIn(0.0, 1.0).toFloat()

                    val fullText2 = if (fullRec.acceptWaveForm(buf, n)) VoiceId.text(fullRec.result)
                    else VoiceId.text(fullRec.partialResult, "partial")
                    val wakeDone = wakeRec.acceptWaveForm(buf, n)
                    val wakeText2 = if (wakeDone) VoiceId.text(wakeRec.result) else VoiceId.text(wakeRec.partialResult, "partial")
                    val hit = VoiceId.WAKE.containsMatchIn(wakeText2) || VoiceId.WAKE.containsMatchIn(fullText2)

                    main.post {
                        level = lvl
                        if (fullText2.isNotBlank()) fullText = fullText2
                        if (wakeText2.isNotBlank() && wakeText2 != "[unk]") wakeText = wakeText2
                        if (hit && !lastDetect) {
                            detections++
                            buzz()
                        }
                        lastDetect = hit
                    }
                }
            } catch (e: Throwable) {
                main.post { status = "❌ Error: ${e.javaClass.simpleName} ${e.message.orEmpty()}" }
            } finally {
                runCatching { rec?.stop() }
                runCatching { rec?.release() }
                runCatching { full?.close() }
                runCatching { wake?.close() }
            }
        }.also { it.start() }
    }

    private fun buzz() {
        runCatching {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    @Composable
    private fun Screen() {
        val prefs = KPrefs(this)
        Column(
            Modifier.fillMaxSize().background(Black).safeDrawingPadding()
                .verticalScroll(rememberScrollState()).padding(22.dp)
        ) {
            Text("Test “Hey K”", color = White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(status, color = Muted)
            Spacer(Modifier.height(22.dp))

            Text("Microphone level", color = Orange, fontWeight = FontWeight.SemiBold)
            Box(Modifier.fillMaxWidth().height(14.dp).padding(top = 6.dp).clip(RoundedCornerShape(7.dp)).background(Panel2)) {
                Box(Modifier.fillMaxWidth(level.coerceAtLeast(0.02f)).height(14.dp).background(Orange))
            }
            Text("Should jump when you talk. If it stays empty, the mic isn't reaching K.", color = Muted, fontSize = 13.sp)

            Spacer(Modifier.height(22.dp))
            Text(
                if (detections > 0) "✅ “Hey K” detected $detections time(s)" else "Waiting for “Hey K”…",
                color = if (detections > 0) Orange else White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )

            Spacer(Modifier.height(18.dp))
            Text("Everything K hears", color = Orange, fontWeight = FontWeight.SemiBold)
            Text(fullText.ifBlank { "…" }, color = White, fontSize = 18.sp)
            Spacer(Modifier.height(12.dp))
            Text("Wake-word detector hears", color = Orange, fontWeight = FontWeight.SemiBold)
            Text(wakeText.ifBlank { "…" }, color = White, fontSize = 18.sp)

            Spacer(Modifier.height(26.dp))
            Text("Checks", color = Orange, fontWeight = FontWeight.SemiBold)
            Check("“Hey K” switch is on", prefs.wakeEnabled)
            Check("Listener service is running", WakeWordService.isRunning)
            Check("Display over other apps", Settings.canDrawOverlays(this@WakeTestActivity))
            Text("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}", color = Muted, fontSize = 13.sp)
            WakeWordService.lastError?.let { Text("Last listener error: $it", color = Orange, fontSize = 13.sp) }
        }
    }

    @Composable
    private fun Check(label: String, ok: Boolean) {
        Text("${if (ok) "✅" else "❌"}  $label", color = White, modifier = Modifier.padding(vertical = 3.dp))
    }

    override fun onDestroy() {
        running = false
        runCatching { thread?.join(500) }
        runCatching { model?.close() }
        WakeWordService.resume(this)
        super.onDestroy()
    }
}
