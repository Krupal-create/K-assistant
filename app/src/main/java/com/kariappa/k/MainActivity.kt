package com.kariappa.k

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch

/** K's home: face lock, setup, Voice ID, K's voice, permissions and AI key. */
class MainActivity : FragmentActivity() {

    private lateinit var prefs: KPrefs
    private lateinit var speaker: Speaker
    private var tick by mutableIntStateOf(0)
    private var unlocked by mutableStateOf(false)
    private var prompting = false
    private var leftAt = 0L
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    private val authenticators =
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = KPrefs(this)
        speaker = Speaker.shared(this)
        speaker.whenReady { tick += 1 }
        unlocked = !prefs.faceLock
        enableEdgeToEdge()
        setContent {
            KTheme {
                if (unlocked) HomeScreen() else LockScreen()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Re-lock if K was in the background for more than 30 seconds.
        if (prefs.faceLock && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > 30_000) unlocked = false
        if (prefs.faceLock && !unlocked) authenticate { unlocked = true }
    }

    override fun onStop() {
        super.onStop()
        leftAt = SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        tick++
        // Android 14+ only lets a mic service start while K is on screen, so (re)start it here.
        if (prefs.wakeEnabled && !WakeWordService.isRunning && granted(Manifest.permission.RECORD_AUDIO) && VoskModels.isReady(this)) {
            WakeWordService.start(this)
        }
    }

    // ---------------- Face lock ----------------

    private fun canAuthenticate() =
        BiometricManager.from(this).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS

    private fun authenticate(onOk: () -> Unit) {
        if (prompting) return
        if (!canAuthenticate()) {
            toast("Set up Face unlock (or a screen lock) in your phone's Settings first.")
            return
        }
        prompting = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false
                onOk()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                prompting = false
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock K")
                .setSubtitle("Look at your phone")
                .setAllowedAuthenticators(authenticators)
                .build()
        )
    }

    @Composable
    private fun LockScreen() {
        Column(
            Modifier.fillMaxSize().background(Black).windowInsetsPadding(WindowInsets.safeDrawing).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(110.dp))
            Spacer(Modifier.height(28.dp))
            Text("K is locked", color = White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Unlock with your face", color = Muted, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = { authenticate { unlocked = true } },
                colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                shape = RoundedCornerShape(50),
                modifier = Modifier.height(52.dp),
            ) { Text("Unlock", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
        }
    }

    // ---------------- Helpers ----------------

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("That screen isn't available on this phone.")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private data class UiState(
        val mic: Boolean,
        val notifications: Boolean,
        val overlay: Boolean,
        val battery: Boolean,
        val modelReady: Boolean,
        val wake: Boolean,
        val trained: Boolean,
        val voiceLock: Boolean,
        val consistency: Float,
        val lastScore: Float,
        val faceLock: Boolean,
        val voices: List<String>,
        val currentVoice: String,
        val allowed: Map<Capability, Boolean>,
        val confirm: Map<Capability, Boolean>,
    )

    private fun readState() = UiState(
        mic = granted(Manifest.permission.RECORD_AUDIO),
        notifications = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
        overlay = Settings.canDrawOverlays(this),
        battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        modelReady = VoskModels.isReady(this),
        wake = prefs.wakeEnabled,
        trained = prefs.voiceProfile != null,
        voiceLock = prefs.voiceLock,
        consistency = prefs.voiceConsistency,
        lastScore = prefs.lastVoiceScore,
        faceLock = prefs.faceLock,
        voices = speaker.englishVoices().map { it.name },
        currentVoice = speaker.currentVoiceName(),
        allowed = Capability.entries.associateWith { prefs.isAllowed(it) },
        confirm = Capability.entries.filter { it.sensitive }.associateWith { prefs.mustConfirm(it) },
    )

    // ---------------- Home ----------------

    @Composable
    private fun HomeScreen() {
        val s = remember(tick) { readState() }
        val scope = rememberCoroutineScope()
        var downloading by remember { mutableStateOf(false) }
        var progress by remember { mutableIntStateOf(0) }
        var threshold by remember { mutableFloatStateOf(prefs.voiceThreshold) }
        var groqKey by remember { mutableStateOf(prefs.groqKey) }
        var groqModel by remember { mutableStateOf(prefs.groqModel) }

        Column(
            Modifier
                .fillMaxSize()
                .background(Black)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // ---- Hero ----
            Box(Modifier.fillMaxWidth().aspectRatio(1.25f), contentAlignment = Alignment.Center) {
                JarvisOrb(OrbMode.IDLE, 0f, Modifier.fillMaxSize())
                Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(84.dp))
            }
            Text(
                "Say “Hey K”, sir.",
                color = White, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            Text(
                if (s.wake) "K is listening for your voice" else "Turn on “Hey K” below to start",
                color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = { startActivity(Intent(this@MainActivity, AssistantActivity::class.java)) },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
            ) { Text("Talk to K", fontWeight = FontWeight.Bold, fontSize = 17.sp) }

            // ---- Setup ----
            Section("Set up") {
                SetupRow("Microphone & notifications", "So K can hear you and show its listener", s.mic && s.notifications, "Allow") {
                    val perms = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    permLauncher.launch(perms.toTypedArray())
                }
                Divider()
                SetupRow(
                    "Voice models",
                    when {
                        downloading -> "Downloading… $progress%"
                        s.modelReady -> "Offline “Hey K” + Voice ID models ready"
                        else -> "Free offline models, about 50 MB (use Wi-Fi)"
                    },
                    s.modelReady,
                    if (downloading) null else "Download",
                ) {
                    scope.launch {
                        downloading = true
                        progress = 0
                        try {
                            VoskModels.download(applicationContext) { progress = it }
                            toast("Voice models ready")
                        } catch (e: Exception) {
                            toast("Download failed: ${e.message}")
                        } finally {
                            downloading = false
                            tick++
                        }
                    }
                }
                Divider()
                SetupRow("Display over other apps", "Lets K appear on top of any app", s.overlay, "Open") {
                    open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                Divider()
                SetupRow("No battery restrictions", "Stops Android from killing the listener", s.battery, "Open") {
                    open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }

            // ---- Voice ID ----
            Section("Voice ID") {
                SetupRow(
                    "Train my voice",
                    if (s.trained) "Trained · consistency ${"%.2f".format(s.consistency)}" else "Say “Hey K” 5 times so K knows it's you",
                    if (s.trained) true else false,
                    if (s.modelReady) (if (s.trained) "Retrain" else "Train") else null,
                    showActionWhenDone = true,
                ) {
                    startActivity(Intent(this@MainActivity, VoiceEnrollActivity::class.java))
                }
                Divider()
                ToggleRow(
                    "Only respond to my voice",
                    if (s.trained) "Others saying “Hey K” are ignored" else "Train your voice first",
                    s.voiceLock && s.trained,
                    enabled = s.trained,
                ) { prefs.voiceLock = it; tick++ }
                if (s.trained && s.voiceLock) {
                    Text(
                        "Strictness: ${"%.2f".format(threshold)}" +
                            if (s.lastScore >= 0) "   ·   your last “Hey K” scored ${"%.2f".format(s.lastScore)}" else "",
                        style = MaterialTheme.typography.bodySmall, color = Muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Slider(
                        value = threshold,
                        onValueChange = { threshold = it },
                        onValueChangeFinished = { prefs.voiceThreshold = threshold },
                        valueRange = 0.30f..0.85f,
                        colors = SliderDefaults.colors(thumbColor = Orange, activeTrackColor = Orange),
                    )
                    Text(
                        "Raise it if others can wake K. Lower it if K ignores you. Set it a little below your usual score.",
                        style = MaterialTheme.typography.bodySmall, color = Muted, modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }

            // ---- Hey K ----
            Section("Hey K") {
                ToggleRow(
                    title = "Listen for “Hey K”",
                    subtitle = when {
                        !s.mic -> "Allow the microphone first"
                        !s.modelReady -> "Download the voice models first"
                        else -> "Always on and offline. After you use K, it stays active for 10 minutes: just speak, no “Hey K” needed. The notification shows what K heard."
                    },
                    checked = s.wake,
                    enabled = s.mic && s.modelReady,
                ) { on ->
                    prefs.wakeEnabled = on
                    if (on) WakeWordService.start(this@MainActivity) else WakeWordService.stop(this@MainActivity)
                    tick++
                }
            }

            // ---- K's voice ----
            Section("K's voice") {
                val idx = s.voices.indexOf(s.currentVoice)
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { pickVoice(s.voices, idx - 1) }, enabled = s.voices.isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous voice", tint = White)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (s.currentVoice.isBlank()) "Default voice" else voiceLabel(s.currentVoice),
                            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        )
                        Text(
                            if (s.voices.isEmpty()) "Loading voices…" else "${idx + 1} of ${s.voices.size}",
                            style = MaterialTheme.typography.bodySmall, color = Muted,
                        )
                    }
                    IconButton(onClick = { pickVoice(s.voices, idx + 1) }, enabled = s.voices.isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next voice", tint = White)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { prefs.voiceName = ""; speaker.applyVoice(""); tick++ }) { Text("Auto (Jarvis-like)") }
                    FilledTonalButton(onClick = { speaker.say("Good evening, sir. All systems are online and ready.") }) { Text("Test voice") }
                }
                Text(
                    "Missing voices? Install them: phone Settings → Text-to-speech → Google → Install voice data → English (UK).",
                    style = MaterialTheme.typography.bodySmall, color = Muted, modifier = Modifier.padding(bottom = 10.dp),
                )
            }

            // ---- Security ----
            Section("Security") {
                ToggleRow(
                    "Face lock",
                    "Ask for your face (or screen lock) when opening K",
                    s.faceLock,
                ) { on ->
                    if (on) {
                        authenticate { prefs.faceLock = true; tick++ }
                    } else {
                        authenticate { prefs.faceLock = false; tick++ }
                    }
                }
            }

            // ---- Permissions ----
            Section("What K is allowed to do") {
                Capability.entries.forEachIndexed { i, cap ->
                    if (i > 0) Divider()
                    val on = s.allowed[cap] == true
                    ToggleRow(cap.title, cap.example, on) { v ->
                        prefs.setAllowed(cap, v)
                        val need = cap.runtimePermissions.filterNot { granted(it) }
                        if (v && need.isNotEmpty()) permLauncher.launch(need.toTypedArray())
                        tick++
                    }
                    if (cap.sensitive && on) {
                        ToggleRow("Ask me before doing it", null, s.confirm[cap] == true, indent = true) { v ->
                            prefs.setConfirm(cap, v)
                            tick++
                        }
                    }
                }
            }

            // ---- AI ----
            Section("AI brain (Groq)") {
                Text(
                    "Questions and anything K doesn't know go to Groq's free AI. K remembers the conversation, so you can ask follow-ups. Your switches above still decide what K may do.",
                    style = MaterialTheme.typography.bodySmall, color = Muted, modifier = Modifier.padding(vertical = 8.dp),
                )
                OutlinedTextField(
                    value = groqKey, onValueChange = { groqKey = it },
                    label = { Text("Groq API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = groqModel, onValueChange = { groqModel = it },
                    label = { Text("Model") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))) }) {
                        Text("Get a free key")
                    }
                    FilledTonalButton(onClick = {
                        prefs.groqKey = groqKey.trim()
                        prefs.groqModel = groqModel.trim().ifBlank { KPrefs.DEFAULT_MODEL }
                        groqModel = prefs.groqModel
                        toast("Saved")
                        tick++
                    }) { Text("Save") }
                }
            }

            // ---- Examples ----
            Section("Try saying") {
                listOf(
                    "Hey K… call Amma",
                    "Message Ravi saying I'll be late",
                    "Open Instagram",
                    "Turn on the torch",
                    "Wake me up at 6:30 am",
                    "Navigate to Madikeri",
                    "What's the weather like for drying coffee?",
                    "Explain black holes simply… and how big is the biggest one?",
                ).forEach { Text("•  $it", modifier = Modifier.padding(vertical = 5.dp)) }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    private fun pickVoice(voices: List<String>, i: Int) {
        if (voices.isEmpty()) return
        val name = voices[(i + voices.size) % voices.size]
        prefs.voiceName = name
        speaker.applyVoice(name)
        speaker.say("Hello sir, this is my new voice.")
        tick++
    }
}

// ---------- Small building blocks ----------

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = Orange,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 26.dp, bottom = 8.dp, start = 4.dp),
    )
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Panel1),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), content = content)
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = Panel2)

@Composable
private fun SetupRow(
    title: String,
    subtitle: String,
    done: Boolean?,
    action: String?,
    showActionWhenDone: Boolean = false,
    onAction: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(if (done == true) Orange else Panel2),
            contentAlignment = Alignment.Center,
        ) {
            if (done == true) Icon(Icons.Filled.Check, null, tint = White, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        if (action != null && (done != true || showActionWhenDone)) {
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean = true,
    indent: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(start = if (indent) 24.dp else 0.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = if (indent) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
                color = if (enabled) White else Muted,
            )
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = Orange, checkedThumbColor = White),
        )
    }
}
