package com.kariappa.k

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

/** K's home: setup checklist, "Hey K" switch, per-action permissions and AI key. */
class MainActivity : ComponentActivity() {

    private lateinit var prefs: KPrefs
    private var tick by mutableIntStateOf(0)
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = KPrefs(this)
        enableEdgeToEdge()
        setContent { KTheme { HomeScreen() } }
    }

    override fun onResume() {
        super.onResume()
        tick++
        // Android 14+ only lets a mic service start while K is on screen, so (re)start it here.
        if (prefs.wakeEnabled && !WakeWordService.isRunning && granted(Manifest.permission.RECORD_AUDIO) && VoskModels.isReady(this)) {
            WakeWordService.start(this)
        }
    }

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
        allowed = Capability.entries.associateWith { prefs.isAllowed(it) },
        confirm = Capability.entries.filter { it.sensitive }.associateWith { prefs.mustConfirm(it) },
    )

    @Composable
    private fun HomeScreen() {
        val s = remember(tick) { readState() }
        val scope = rememberCoroutineScope()
        var downloading by remember { mutableStateOf(false) }
        var progress by remember { mutableIntStateOf(0) }
        var groqKey by remember { mutableStateOf(prefs.groqKey) }
        var groqModel by remember { mutableStateOf(prefs.groqModel) }

        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // ---- Header ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Orb(active = false, thinking = false, level = 0f, size = 72.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("K", fontSize = 40.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                    Text("Your personal voice assistant", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = { startActivity(Intent(this@MainActivity, AssistantActivity::class.java)) },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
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
                    "Wake-word model",
                    when {
                        downloading -> "Downloading… $progress%"
                        s.modelReady -> "Offline “Hey K” detector is ready"
                        else -> "Free offline model, about 36 MB (Wi-Fi recommended)"
                    },
                    s.modelReady,
                    if (downloading) null else "Download",
                ) {
                    scope.launch {
                        downloading = true
                        progress = 0
                        try {
                            VoskModels.download(applicationContext) { progress = it }
                            toast("“Hey K” model ready")
                        } catch (e: Exception) {
                            toast("Download failed: ${e.message}")
                        } finally {
                            downloading = false
                            tick++
                        }
                    }
                }
                Divider()
                SetupRow("Display over other apps", "Lets “Hey K” pop up on top of any app", s.overlay, "Open") {
                    open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                Divider()
                SetupRow("No battery restrictions", "Stops Android from killing the listener", s.battery, "Open") {
                    open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
                Divider()
                SetupRow("Assistant gesture (optional)", "Default apps → Digital assistant → K, if listed", null, "Open") {
                    open(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                }
            }

            // ---- Wake word ----
            Section("Hey K") {
                ToggleRow(
                    title = "Listen for “Hey K”",
                    subtitle = when {
                        !s.mic -> "Allow the microphone first"
                        !s.modelReady -> "Download the wake-word model first"
                        else -> "Always-on, offline. Uses some battery. A notification shows while it listens."
                    },
                    checked = s.wake,
                    enabled = s.mic && s.modelReady,
                ) { on ->
                    prefs.wakeEnabled = on
                    if (on) WakeWordService.start(this@MainActivity) else WakeWordService.stop(this@MainActivity)
                    tick++
                }
                Text(
                    "Other ways to call K: the Quick Settings tile (pull down twice → edit → drag “Talk to K”), the app icon, or the notification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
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
                    "When K doesn't understand a command, it asks Groq's free AI. The AI only picks an action. Your switches above still decide what's allowed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                OutlinedTextField(
                    value = groqKey,
                    onValueChange = { groqKey = it },
                    label = { Text("Groq API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = groqModel,
                    onValueChange = { groqModel = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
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
                    "WhatsApp Appa saying reached home",
                    "Open Instagram",
                    "Turn on the torch",
                    "Wake me up at 6:30 am",
                    "Set a timer for 10 minutes",
                    "Navigate to Madikeri",
                    "Play lo-fi music on YouTube",
                    "What's the time? / Battery level",
                    "Turn on Wi-Fi",
                    "Anything else → AI (if on)",
                ).forEach {
                    Text("•  $it", modifier = Modifier.padding(vertical = 5.dp))
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// ---------- Small building blocks ----------

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        letterSpacing = 1.5.sp,
        modifier = Modifier.padding(top = 26.dp, bottom = 8.dp, start = 4.dp),
    )
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), content = content)
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

@Composable
private fun SetupRow(title: String, subtitle: String, done: Boolean?, action: String?, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(if (done == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (done == true) {
                Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (action != null && done != true) {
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
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
