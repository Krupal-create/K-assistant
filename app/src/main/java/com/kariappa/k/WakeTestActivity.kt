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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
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
            status = "Microphone permission is missing. Go back → Set up → Allow."
            return
        }
        if (!VoskModels.isReady(this)) {
            status = "The voice model isn't downloaded. Go back → Set up → Download."
            return
        }
        lifecycleScope.launch {
            try {
                model = withContext(Dispatchers.IO) { VoskHolder.get(this@WakeTestActivity) }
                status = "Say “Hey K” a few times"
                startMic()
            } catch (e: Throwable) {
                status = "Couldn't load the voice model: ${e.javaClass.simpleName} ${e.message.orEmpty()}"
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
                    main.post { status = "The microphone couldn't be opened. Another app may be using it." }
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
                main.post { status = "Error: ${e.javaClass.simpleName} ${e.message.orEmpty()}" }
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
        val ok = status.startsWith("Say")
        val lvl by animateFloatAsState(level, tween(90), label = "lvl")
        // Flash the ring each time "Hey K" is heard
        val flash = remember { Animatable(0f) }
        LaunchedEffect(detections) {
            if (detections > 0) {
                flash.snapTo(1f)
                flash.animateTo(0f, tween(900))
            }
        }
        val idle = rememberInfiniteTransition(label = "idle")
        val breathe by idle.animateFloat(0.92f, 1.04f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "b")

        Column(
            Modifier.fillMaxSize().background(Black).safeDrawingPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Text("Test “Hey K”", color = White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(status, color = if (ok || status.startsWith("Loading")) Muted else Orange, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))

            // ---- Detection ----
            Card {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val r = size.minDimension / 2f
                            drawCircle(Orange.copy(alpha = 0.10f + 0.35f * flash.value), r * (0.82f + 0.18f * flash.value))
                            drawCircle(
                                Orange.copy(alpha = 0.35f + 0.65f * flash.value), r * 0.80f * breathe,
                                style = Stroke(width = 3.dp.toPx()),
                            )
                            drawCircle(Orange.copy(alpha = 0.25f + 0.5f * lvl), r * (0.55f + 0.2f * lvl))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$detections", color = White, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                            Text(if (detections == 1) "time" else "times", color = White.copy(alpha = 0.8f), fontSize = 12.sp)
                        }
                    }
                    Text(
                        if (detections > 0) "“Hey K” detected" else "Waiting for “Hey K”…",
                        color = if (detections > 0) Orange else White,
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp),
                    )
                    Text("Your phone buzzes each time K hears it.", color = Muted, fontSize = 13.sp)
                }
            }

            // ---- Microphone ----
            SectionLabel("Microphone")
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Level", color = White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("${(lvl * 100).toInt()}%", color = Orange, fontWeight = FontWeight.SemiBold)
                }
                Canvas(Modifier.fillMaxWidth().height(28.dp).padding(top = 10.dp)) {
                    val segs = 24
                    val gap = 3.dp.toPx()
                    val w = (size.width - gap * (segs - 1)) / segs
                    val lit = (lvl * segs)
                    for (i in 0 until segs) {
                        val f = (lit - i).coerceIn(0f, 1f)
                        drawRoundRect(
                            if (f > 0f) Orange.copy(alpha = 0.35f + 0.65f * f) else Panel2,
                            Offset(i * (w + gap), 0f), Size(w, size.height), CornerRadius(w / 3),
                        )
                    }
                }
                Text(
                    "Should jump when you talk. If it stays empty, the mic isn't reaching K.",
                    color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }

            // ---- What K hears ----
            SectionLabel("What K hears")
            Card {
                Heard("Everything", fullText)
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(Panel2))
                Heard("Wake-word detector", wakeText)
            }

            // ---- Checks ----
            SectionLabel("Checks")
            Card {
                Check("“Hey K” switch", prefs.wakeEnabled)
                Check("Listener service", WakeWordService.isRunning)
                Check("Display over other apps", Settings.canDrawOverlays(this@WakeTestActivity))
            }
            WakeWordService.lastError?.let {
                Text("Last listener error: $it", color = Orange, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            }
            Text(
                "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
                color = Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp),
                textAlign = TextAlign.Center,
            )
        }
    }

    @Composable
    private fun Card(content: @Composable ColumnScope.() -> Unit) {
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(22.dp)).background(Panel1)
                .border(1.dp, Panel2, RoundedCornerShape(22.dp)).padding(16.dp),
            content = content,
        )
    }

    @Composable
    private fun SectionLabel(text: String) {
        Text(
            text.uppercase(), color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp,
            modifier = Modifier.padding(top = 22.dp, start = 6.dp),
        )
    }

    @Composable
    private fun Heard(label: String, text: String) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(text.ifBlank { "…" }, color = White, fontSize = 18.sp, modifier = Modifier.padding(top = 2.dp))
    }

    @Composable
    private fun Check(label: String, ok: Boolean) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = White, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(if (ok) Orange.copy(alpha = 0.16f) else Panel2)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (ok) Orange else Muted))
                Spacer(Modifier.width(6.dp))
                Text(if (ok) "On" else "Off", color = if (ok) Orange else Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    override fun onDestroy() {
        running = false
        runCatching { thread?.join(500) }
        WakeWordService.resume(this)
        super.onDestroy()
    }
}
