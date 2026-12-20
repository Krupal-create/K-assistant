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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.ui.draw.scale
import androidx.compose.material.icons.filled.Home
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.animateContentSize
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** K's home: setup, "Hey K", AI key, K's voice, security, permissions. */
class MainActivity : ComponentActivity() {

    private lateinit var prefs: KPrefs
    private lateinit var speaker: Speaker
    private var tick by mutableIntStateOf(0)
    private var ready by mutableStateOf(false)

    /** SETUP = first launch (everything on one page) · HOME = logo + Talk · SETTINGS = all the settings. */
    private enum class Page { SETUP, HOME, SETTINGS }
    private var page by mutableStateOf(Page.HOME)
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = KPrefs(this)
        speaker = Speaker.shared(this)
        speaker.whenReady { tick += 1 }
        // Setup shows until permissions and the AI brain are done; after that K always opens on Home.
        if (!prefs.onboarded && readState().requiredMissing.isEmpty()) prefs.onboarded = true
        page = if (prefs.onboarded) Page.HOME else Page.SETUP
        enableEdgeToEdge()
        setContent {
            KTheme {
                AnimatedContent(
                    targetState = ready,
                    transitionSpec = {
                        (fadeIn(tween(450)) + scaleIn(tween(450, easing = FastOutSlowInEasing), initialScale = 0.92f)) togetherWith
                            fadeOut(tween(300))
                    },
                    label = "loader",
                ) { isReady ->
                    if (!isReady) {
                        BootScreen { ready = true }
                    } else {
                        BackHandler(enabled = page == Page.SETTINGS) { page = Page.HOME }
                        Box(Modifier.fillMaxSize().background(Black)) {
                            AnimatedContent(
                                targetState = page,
                                transitionSpec = {
                                    if (initialState == Page.SETUP) {
                                        // Setup finished: the new Home grows in while setup recedes.
                                        (fadeIn(tween(420, delayMillis = 120)) +
                                            scaleIn(tween(520, delayMillis = 120, easing = FastOutSlowInEasing), initialScale = 0.85f)) togetherWith
                                            (fadeOut(tween(200)) + scaleOut(tween(320), targetScale = 1.08f))
                                    } else {
                                        // Material "shared axis": slide + fade through, direction follows the menu.
                                        val forward = targetState.ordinal > initialState.ordinal
                                        val ease = FastOutSlowInEasing
                                        (slideInHorizontally(tween(380, easing = ease)) { w -> if (forward) w / 5 else -w / 5 } +
                                            fadeIn(tween(260, delayMillis = 110, easing = LinearOutSlowInEasing))) togetherWith
                                            (slideOutHorizontally(tween(380, easing = ease)) { w -> if (forward) -w / 5 else w / 5 } +
                                                fadeOut(tween(110, easing = FastOutLinearInEasing)))
                                    }.using(SizeTransform(clip = false))
                                },
                                modifier = Modifier.fillMaxSize(),
                                label = "page",
                            ) { p ->
                                when (p) {
                                    Page.HOME -> HomeMain()
                                    Page.SETUP, Page.SETTINGS -> FullPage(p)
                                }
                            }
                            // The menu floats over the page: only the curved box shows, the rest is see-through.
                            if (page != Page.SETUP) Box(Modifier.align(Alignment.BottomCenter)) { BottomMenu() }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        tick++
        // Android 14+ only lets a mic service start while K is on screen, so (re)start it here.
        // Starting from the foreground also gives K's mic full access again, if Android had muted it.
        if (prefs.wakeEnabled && granted(Manifest.permission.RECORD_AUDIO) && VoskModels.isReady(this)) {
            WakeWordService.start(this)
        }
    }

    /** Real checks shown on the boot screen. */
    private fun bootChecks(): List<Pair<String, Boolean>> = listOf(
        "Voice engine online" to true,
        "Microphone access" to granted(Manifest.permission.RECORD_AUDIO),
        "Offline “Hey K” listener" to (VoskModels.isReady(this) && prefs.wakeEnabled),
        "Floating panel permission" to Settings.canDrawOverlays(this),
        "App control (Accessibility)" to ScreenControl.enabled,
        "AI brain" to (prefs.groqKey.isNotBlank()),
    )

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
        val fullScreen: Boolean,
        val xiaomi: Boolean,
        val accessibility: Boolean,
        val key: String,
        val aiStatus: String,
        val aiOk: Boolean,
        val modelChoice: String,
        val resolvedModel: String,
        val pinSaved: Boolean,
        val trained: Boolean,
        val voiceLock: Boolean,
        val consistency: Float,
        val lastScore: Float,
        val unlockOn: Boolean,
        val voices: List<String>,
        val currentVoice: String,
        val voiceStyle: String,
        val grokVoice: String,
        val hasXaiVoiceKey: Boolean,
        val aiKeyIsXai: Boolean,
        val allowed: Map<Capability, Boolean>,
        val confirm: Map<Capability, Boolean>,
    ) {
        private val setupChecks get() = listOf(mic && notifications, modelReady, overlay, accessibility, fullScreen)
        val setupDone get() = setupChecks.count { it }
        val setupTotal get() = setupChecks.size

        /** What must be done before first-time setup can finish: permissions, then the AI brain. */
        val requiredMissing: List<String>
            get() = buildList {
                if (!(mic && notifications)) add("Microphone & notifications")
                if (!modelReady) add("Offline voice model")
                if (!overlay) add("Display over other apps")
                if (!accessibility) add("Control apps (Accessibility)")
                if (key.isBlank()) add("AI brain API key")
            }
    }

    private fun readState() = UiState(
        mic = granted(Manifest.permission.RECORD_AUDIO),
        notifications = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
        overlay = Settings.canDrawOverlays(this),
        battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        modelReady = VoskModels.isReady(this),
        wake = prefs.wakeEnabled,
        fullScreen = Build.VERSION.SDK_INT < 34 ||
            getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent(),
        xiaomi = Build.MANUFACTURER.lowercase().let { it.contains("xiaomi") || it.contains("redmi") || it.contains("poco") },
        accessibility = ScreenControl.enabled,
        key = prefs.groqKey,
        aiStatus = prefs.aiStatus,
        aiOk = prefs.aiOk,
        modelChoice = prefs.groqModel,
        resolvedModel = prefs.aiResolvedModel,
        pinSaved = prefs.pinEncrypted.isNotBlank(),
        trained = prefs.voiceTrained,
        voiceLock = prefs.voiceLock,
        consistency = prefs.voiceConsistency,
        lastScore = prefs.lastVoiceScore,
        unlockOn = prefs.unlockEnabled,
        voices = speaker.englishVoices().map { it.name },
        currentVoice = speaker.currentVoiceName(),
        voiceStyle = prefs.voiceStyle,
        grokVoice = prefs.grokVoice,
        hasXaiVoiceKey = prefs.xaiVoiceKey.isNotBlank(),
        aiKeyIsXai = prefs.groqKey.trim().startsWith("xai-"),
        allowed = Capability.entries.associateWith { prefs.isAllowed(it) },
        confirm = Capability.entries.filter { it.sensitive }.associateWith { prefs.mustConfirm(it) },
    )

    // ---------------- Home (logo in the centre, settings icon top right) ----------------

    @Composable
    private fun HomeMain() {
        // Home is blank for now. Problem messages still show here if something goes wrong.
        Column(
            Modifier.fillMaxSize().background(Black)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            ProblemCards()
        }
    }

    /** Listener problems and crash details, shown on Home and in Settings. */
    @Composable
    private fun ProblemCards() {
        WakeWordService.lastError?.let {
            Text("Listener problem: $it", color = Orange, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        }
        KApp.lastCrash(this@MainActivity)?.let { crash ->
            val clipboard = LocalClipboardManager.current
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Panel1),
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp).border(1.dp, Orange, RoundedCornerShape(18.dp)),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("K stopped unexpectedly", color = Orange, fontWeight = FontWeight.Bold)
                    Text(
                        crash.lines().take(4).joinToString("\n"),
                        color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp),
                    )
                    Text("Copy this and send it to Claude so it can be fixed.", color = White, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        FilledTonalButton(onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(crash))
                            toast("Copied")
                        }) { Text("Copy details") }
                        TextButton(onClick = { KApp.clearCrash(this@MainActivity); tick++ }) { Text("Dismiss") }
                    }
                }
            }
        }
    }

    // ---------------- Bottom menu ----------------

    @Composable
    private fun BottomMenu() {
        Box(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 28.dp, end = 28.dp, top = 22.dp, bottom = 8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().height(62.dp)
                    .clip(RoundedCornerShape(31.dp))
                    .background(Panel1)
                    .border(1.dp, Panel2, RoundedCornerShape(31.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MenuItem(Page.HOME, "Home", Icons.Filled.Home, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))   // room for the K button
                MenuItem(Page.SETTINGS, "Settings", Icons.Filled.Settings, Modifier.weight(1f))
            }
            ActivateKButton(
                Modifier.align(Alignment.Center).offset(y = (-14).dp)
            ) {
                // Opens K's popup right here (the full-screen view is used only if the popup can't show).
                if (Settings.canDrawOverlays(this@MainActivity)) WakeWordService.talk(this@MainActivity)
                else startActivity(Intent(this@MainActivity, AssistantActivity::class.java))
            }
        }
    }

    @Composable
    private fun MenuItem(target: Page, label: String, icon: ImageVector, modifier: Modifier) {
        val selected = target == page
        val tint by animateColorAsState(if (selected) Orange else Muted, tween(300), label = "tint")
        val grow by animateFloatAsState(if (selected) 1.08f else 1f, spring(dampingRatio = 0.5f, stiffness = 400f), label = "grow")
        Column(
            modifier.fillMaxHeight()
                .clickable(remember { MutableInteractionSource() }, indication = null) { page = target },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp).scale(grow))
            Spacer(Modifier.height(2.dp))
            Text(label, color = tint, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        }
    }

    /** The "activate K" button in the middle of the menu: your K logo in an orange AI ring. */
    @Composable
    private fun ActivateKButton(modifier: Modifier, onClick: () -> Unit) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val press by animateFloatAsState(if (pressed) 0.88f else 1f, spring(dampingRatio = 0.45f, stiffness = 500f), label = "press")
        val loop = rememberInfiniteTransition(label = "k")
        val ring by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing)), label = "ring")
        val spin by loop.animateFloat(0f, 360f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "spin")
        val breathe by loop.animateFloat(0.94f, 1.04f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "breathe")

        Box(modifier.size(88.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                // Soft orange glow + pulses going out
                drawCircle(Brush.radialGradient(listOf(Orange.copy(alpha = 0.35f), Color.Transparent), center, r), r)
                for (k in 0 until 2) {
                    val p = (ring + k * 0.5f) % 1f
                    drawCircle(Orange.copy(alpha = (1f - p) * 0.5f), r * (0.66f + 0.34f * p), style = Stroke(1.5.dp.toPx()))
                }
            }
            Box(Modifier.size(66.dp).scale(press * breathe), contentAlignment = Alignment.Center) {
                // Spinning AI ring: orange → white → orange
                Canvas(Modifier.fillMaxSize()) {
                    rotate(spin) {
                        drawCircle(
                            Brush.sweepGradient(listOf(Orange, Color(0xFFFFB37A), Color.White, Orange, Color(0xFF7A2200), Orange)),
                            size.minDimension / 2f,
                        )
                    }
                }
                // Black core with your K logo
                Box(
                    Modifier.size(58.dp).clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Color(0xFF1E1410), Black)))
                        .clickable(interaction, indication = null) { onClick() },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(painterResource(R.drawable.k_status_logo), contentDescription = "Talk to K", modifier = Modifier.size(32.dp))
                }
                // "AI" badge
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-2).dp)
                        .clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(Orange, Color(0xFFFF7A2E))))
                        .border(1.5.dp, Black, RoundedCornerShape(50))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text("AI", color = White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp)
                }
            }
        }
    }

    // ---------------- First-time setup page & Settings page ----------------

    @Composable
    private fun FullPage(p: Page) {
        val s = remember(tick) { readState() }
        val scope = rememberCoroutineScope()
        var downloading by remember { mutableStateOf(false) }
        var progress by remember { mutableIntStateOf(0) }
        var boost by remember { mutableFloatStateOf(prefs.micBoost) }
        var threshold by remember { mutableFloatStateOf(prefs.voiceThreshold) }
        var showKeyDialog by remember { mutableStateOf(false) }
        var showModelDialog by remember { mutableStateOf(false) }
        var showPinDialog by remember { mutableStateOf(false) }
        var showRemoveDialog by remember { mutableStateOf(false) }
        var testing by remember { mutableStateOf(false) }

        fun testAi() {
            testing = true
            scope.launch {
                val msg = try {
                    GroqBrain.test(this@MainActivity)
                } catch (e: AiException) {
                    prefs.aiOk = false; prefs.aiStatus = e.reason; e.reason
                } catch (e: Exception) {
                    val r = "Test failed: ${e.message ?: e.javaClass.simpleName}"
                    prefs.aiOk = false; prefs.aiStatus = r; r
                }
                testing = false
                toast(msg)
                tick++
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(Black)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(
                    if (p == Page.SETUP) WindowInsets.safeDrawing
                    else WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            if (p == Page.SETTINGS) {
                // ---- Top bar (no big logo in settings) ----
                Text(
                    "Settings", color = White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )
                Text("Everything from setup. Change anything here.", color = Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 14.dp))
                StatusCard(s)
            } else {
                // ---- Hero (first-time setup page) ----
                Box(Modifier.fillMaxWidth().aspectRatio(1.3f), contentAlignment = Alignment.Center) {
                    JarvisOrb(OrbMode.IDLE, 0f, Modifier.fillMaxSize())
                    Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(80.dp))
                }
                Text(
                    "Say “Hey K”, Sir", color = White, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (s.wake) "K is listening for you" else "Set up K below, then turn on “Hey K”",
                    color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = { startActivity(Intent(this@MainActivity, AssistantActivity::class.java)) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                ) { Text("Talk to K", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                Spacer(Modifier.height(10.dp))
            }
            if (p == Page.SETUP) {
                OutlinedButton(
                    onClick = { startActivity(Intent(this@MainActivity, WakeTestActivity::class.java)) },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(50),
                ) { Text("Test “Hey K”", color = White, fontWeight = FontWeight.SemiBold) }
            }
            ProblemCards()

            GroupLabel("Get ready")
            // ---- Setup ----
            Section("Phone permissions", "${s.setupDone} of ${s.setupTotal} ready", collapsible = p == Page.SETTINGS, startOpen = s.setupDone < s.setupTotal) {
                SetupRow("Microphone & notifications", "So K can hear you and show its listener", s.mic && s.notifications, "Allow") {
                    val perms = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    permLauncher.launch(perms.toTypedArray())
                }
                Divider()
                SetupRow(
                    "Offline voice model",
                    when {
                        downloading -> "Downloading… $progress%"
                        s.modelReady -> "“Hey K” works even without internet"
                        else -> "Free, about 36 MB (use Wi-Fi). Needed for “Hey K”"
                    },
                    s.modelReady,
                    if (downloading) null else "Download",
                ) {
                    scope.launch {
                        downloading = true
                        progress = 0
                        try {
                            VoskModels.download(applicationContext) { progress = it }
                            toast("Voice model ready")
                        } catch (e: Exception) {
                            toast("Download failed: ${e.message}")
                        } finally {
                            downloading = false
                            tick++
                        }
                    }
                }
                Divider()
                SetupRow("Display over other apps", "So K's panel can stay on screen over any app", s.overlay, "Open") {
                    open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                Divider()
                SetupRow(
                    "Control apps (Accessibility)",
                    "Lets K search, tap, type, lock and unlock. If it's greyed out: phone Settings → Apps → K → ⋮ → Allow restricted settings",
                    s.accessibility, "Open",
                ) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                Divider()
                SetupRow("No battery restrictions (optional)", "On or off, your choice. Off helps K keep listening", s.battery, "Open") {
                    open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
                if (Build.VERSION.SDK_INT >= 34) {
                    Divider()
                    SetupRow("Show on lock screen", "Lets “Hey K” wake the screen while locked", s.fullScreen, "Open") {
                        open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                    }
                }
                if (s.xiaomi) {
                    Divider()
                    SetupRow(
                        "Xiaomi / Redmi / POCO pop-ups",
                        "Turn on: Display pop-up windows while running in background, Show on lock screen, and Autostart",
                        null, "Open",
                    ) {
                        val miui = Intent("miui.intent.action.APP_PERM_EDITOR")
                            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                            .putExtra("extra_pkgname", packageName)
                        try {
                            startActivity(miui)
                        } catch (e: Exception) {
                            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        }
                    }
                }
            }
            // ---- AI brain ----
            Section("AI brain", "Answers, emails and actions inside apps") {
                AiKeyCard(
                    s = s, testing = testing,
                    onEdit = { showKeyDialog = true },
                    onTest = { testAi() },
                    onRemove = { showRemoveDialog = true },
                    onModel = { showModelDialog = true },
                )
            }

            GroupLabel("Listening")
            // ---- Hey K ----
            Section("Hey K", if (s.wake) "Listening for your wake word" else "Off") {
                ToggleRow(
                    title = "Listen for “Hey K” / “Hi K”",
                    subtitle = when {
                        !s.mic -> "Allow the microphone first"
                        !s.modelReady -> "Download the offline voice model first"
                        else -> "Works offline. K's panel then stays open and keeps listening while you use apps."
                    },
                    checked = s.wake,
                    enabled = s.mic && s.modelReady,
                ) { on ->
                    prefs.wakeEnabled = on
                    if (on) WakeWordService.start(this@MainActivity) else WakeWordService.stop(this@MainActivity)
                    if (on && !Settings.canDrawOverlays(this@MainActivity)) {
                        toast("Allow “Display over other apps” so K can pop up when you say Hey K")
                        open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    }
                    tick++
                }
                Divider()
                Text("Voice boost: ${boost.toInt()}×", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
                Text(
                    "Raise it if K misses a soft or slow “Hey K”. Lower it if K triggers by itself.",
                    style = MaterialTheme.typography.bodySmall, color = Muted,
                )
                Slider(
                    value = boost,
                    onValueChange = { boost = it },
                    onValueChangeFinished = {
                        prefs.micBoost = boost
                        if (prefs.wakeEnabled) {
                            WakeWordService.pause(this@MainActivity)
                            WakeWordService.resume(this@MainActivity)
                        }
                    },
                    valueRange = 1f..6f, steps = 4,
                    colors = SliderDefaults.colors(thumbColor = Orange, activeTrackColor = Orange),
                )
            }

            // ---- Voice ID ----
            Section("Voice ID", if (s.trained && s.voiceLock) "Only your voice" else if (s.trained) "Trained, not enforced" else "Not trained") {
                SetupRow(
                    "Train my voice",
                    if (s.trained) String.format(java.util.Locale.ENGLISH, "Trained · consistency %.2f", s.consistency)
                    else "Say “Hey K” 6 times so K knows it's you",
                    s.trained, if (s.trained) "Retrain" else "Train", showActionWhenDone = true,
                ) { startActivity(Intent(this@MainActivity, VoiceEnrollActivity::class.java)) }
                if (s.trained) {
                    OutlinedButton(
                        onClick = {
                            startActivity(Intent(this@MainActivity, VoiceEnrollActivity::class.java).putExtra(VoiceEnrollActivity.EXTRA_TEST, true))
                        },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, tint = White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Test my voice", color = White)
                    }
                }
                Divider()
                ToggleRow(
                    "Only respond to my voice",
                    if (s.trained) "Others saying “Hey K” are ignored, on the lock screen too. Needed for voice unlock."
                    else "Train your voice first",
                    s.voiceLock && s.trained,
                    enabled = s.trained,
                ) {
                    prefs.voiceLock = it
                    if (prefs.wakeEnabled) { WakeWordService.pause(this@MainActivity); WakeWordService.resume(this@MainActivity) }
                    tick++
                }
                if (s.trained && s.voiceLock) {
                    Text(
                        String.format(java.util.Locale.ENGLISH, "Strictness: %.2f", threshold) +
                            if (s.lastScore >= 0) String.format(java.util.Locale.ENGLISH, "   ·   your last “Hey K”: %.2f", s.lastScore) else "",
                        style = MaterialTheme.typography.bodySmall, color = Muted, modifier = Modifier.padding(top = 8.dp),
                    )
                    Slider(
                        value = threshold,
                        onValueChange = { threshold = it },
                        onValueChangeFinished = { prefs.voiceThreshold = threshold },
                        valueRange = 0.15f..0.80f,
                        colors = SliderDefaults.colors(thumbColor = Orange, activeTrackColor = Orange),
                    )
                    Text(
                        "If K ignores you, move it left (a little below your usual score). If others can wake K, move it right.",
                        style = MaterialTheme.typography.bodySmall, color = Muted, modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }

            GroupLabel("Voice")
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
                    FilledTonalButton(onClick = { speaker.say("Good evening, Sir. All systems are online.") }) { Text("Test voice") }
                }
            }

            GroupLabel("Privacy & access")
            // ---- Security ----
            Section("Security", if (s.unlockOn && s.pinSaved) "Voice unlock on" else "Voice unlock off") {
                SetupRow(
                    "Phone PIN for voice unlock",
                    if (s.pinSaved) "Saved, encrypted on this phone" else "Numbers only. Stored encrypted, never leaves the phone",
                    s.pinSaved, if (s.pinSaved) "Change" else "Save PIN", showActionWhenDone = true,
                ) { showPinDialog = true }
                Divider()
                ToggleRow(
                    "Unlock with “Hey K, unlock my phone”",
                    when {
                        !s.pinSaved -> "Save your PIN first"
                        !(s.trained && s.voiceLock) -> "Also needs Voice ID, so only YOUR voice can unlock"
                        else -> "Only works when K recognises your voice"
                    },
                    s.unlockOn && s.pinSaved,
                    enabled = s.pinSaved,
                ) { prefs.unlockEnabled = it; tick++ }
                Text(
                    "Voice unlock only works when K has recognised YOUR voice (Voice ID). Voice matching is good but not " +
                        "as strong as your fingerprint or face, so use it with care. Some phones don't let apps type the PIN.",
                    color = Orange, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp),
                )
            }

            // ---- Permissions ----
            Section("What K is allowed to do", "${s.allowed.count { it.value }} of ${s.allowed.size} allowed", collapsible = true, startOpen = false) {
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

            GroupLabel("Help")
            // ---- Examples ----
            Section("Try saying", "Examples to get started", collapsible = true, startOpen = p == Page.SETUP) {
                listOf(
                    "Hey K… call Amma",
                    "Message Ravi saying I'll be late",
                    "Open Gmail… search tech… tap the first email",
                    "Compose an email to my manager asking for leave",
                    "Open WhatsApp… tap Appa… type reached home… send",
                    "Open YouTube… search Arijit songs… scroll down",
                    "Lock screen  ·  Unlock my phone",
                    "What's the weather like for drying coffee?",
                    "Bye K",
                ).forEach { Text("•  $it", modifier = Modifier.padding(vertical = 5.dp)) }
            }
            if (p == Page.SETUP) {
                val missing = s.requiredMissing
                LaunchedEffect(missing.isEmpty()) {
                    // Permissions and AI brain are done: next time K opens on Home.
                    if (missing.isEmpty()) prefs.onboarded = true
                }
                Spacer(Modifier.height(24.dp))
                if (missing.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel1)
                            .border(1.dp, Orange.copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(14.dp)
                    ) {
                        Text("Before you finish, Sir", color = Orange, fontWeight = FontWeight.Bold)
                        Text("K needs these to work. Setup opens again until they're done.", color = Muted, fontSize = 12.sp)
                        missing.forEach { m ->
                            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(Orange))
                                Spacer(Modifier.width(8.dp))
                                Text(m, color = White, fontSize = 14.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Button(
                    onClick = { prefs.onboarded = true; page = Page.HOME },
                    enabled = missing.isEmpty(),
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Orange, contentColor = White,
                        disabledContainerColor = Panel2, disabledContentColor = Muted,
                    ),
                ) { Text("Finish setup", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                Text(
                    "You can change all of this later from Settings in the menu.",
                    color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
            Spacer(Modifier.height(if (p == Page.SETTINGS) 116.dp else 32.dp))
            if (p == Page.SETTINGS) Spacer(Modifier.navigationBarsPadding())
        }

        if (showKeyDialog) {
            KeyDialog(
                initial = s.key,
                onDismiss = { showKeyDialog = false },
                onSave = { key ->
                    prefs.groqKey = key.trim()
                    prefs.aiResolvedModel = ""
                    prefs.groqModel = "auto"
                    showKeyDialog = false
                    tick++
                    testAi()
                },
            )
        }
        if (showModelDialog) {
            ModelDialog(
                current = s.modelChoice,
                onDismiss = { showModelDialog = false },
                onPick = { m ->
                    prefs.groqModel = m
                    showModelDialog = false
                    tick++
                    testAi()
                },
            )
        }
        if (showRemoveDialog) {
            AlertDialog(
                onDismissRequest = { showRemoveDialog = false },
                containerColor = Panel1,
                icon = { Icon(Icons.Filled.Delete, null, tint = Orange) },
                title = { Text("Remove API key?") },
                text = { Text("K won't be able to answer questions or work inside apps until you add a key again.", color = Muted) },
                confirmButton = {
                    Button(
                        onClick = {
                            prefs.groqKey = ""; prefs.aiStatus = ""; prefs.aiOk = false; prefs.aiResolvedModel = ""
                            showRemoveDialog = false
                            tick++
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                    ) { Text("Remove") }
                },
                dismissButton = { TextButton(onClick = { showRemoveDialog = false }) { Text("Cancel") } },
            )
        }
        if (showPinDialog) {
            PinDialog(
                onDismiss = { showPinDialog = false },
                onSave = { pin ->
                    prefs.pinEncrypted = SecureStore.encrypt(pin)
                    showPinDialog = false
                    toast("PIN saved securely")
                    tick++
                },
            )
        }
    }

    private fun pickVoice(voices: List<String>, i: Int) {
        if (voices.isEmpty()) return
        val name = voices[(i + voices.size) % voices.size]
        prefs.voiceName = name
        speaker.applyVoice(name)
        speaker.say("Hello Sir, this is my new voice.")
        tick++
    }

    // ---------------- AI key card & dialogs ----------------

    @Composable
    private fun AiKeyCard(
        s: UiState,
        testing: Boolean,
        onEdit: () -> Unit,
        onTest: () -> Unit,
        onRemove: () -> Unit,
        onModel: () -> Unit,
    ) {
        if (s.key.isBlank()) {
            Column(Modifier.padding(vertical = 10.dp)) {
                Text("No API key yet", fontWeight = FontWeight.SemiBold)
                Text(
                    "Add a free key so K can answer questions, write emails and work inside apps. " +
                        "Groq, Grok (xAI), OpenAI, OpenRouter and Gemini keys all work.",
                    color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onEdit,
                        colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                        shape = RoundedCornerShape(50),
                    ) { Text("Add API key", fontWeight = FontWeight.Bold) }
                    TextButton(onClick = { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))) }) {
                        Text("Get a free Groq key")
                    }
                }
            }
            return
        }
        val provider = GroqBrain.provider(s.key).name
        val masked = s.key.take(4) + " •••• •••• " + s.key.takeLast(4)
        val modelText = if (s.modelChoice == "auto") "Auto" + (if (s.resolvedModel.isNotBlank()) " · ${s.resolvedModel}" else "") else s.modelChoice
        Column(Modifier.padding(top = 6.dp, bottom = 4.dp)) {
            // Key
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel2.copy(alpha = 0.55f))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(provider, color = Orange, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = Orange, strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Testing…", color = Muted, fontSize = 12.sp)
                    } else {
                        Box(
                            Modifier.size(8.dp).clip(CircleShape)
                                .background(if (s.aiOk) Color(0xFF3DDC84) else if (s.aiStatus.isBlank()) Muted else Orange)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (s.aiOk) "Connected" else if (s.aiStatus.isBlank()) "Not tested" else "Problem",
                            color = if (s.aiOk) White else Muted, fontSize = 12.sp,
                        )
                    }
                }
                Text(masked, color = White, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
                if (!testing && !s.aiOk && s.aiStatus.isNotBlank()) {
                    Text(s.aiStatus, color = Orange, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            // Model
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp))
                    .background(Panel2.copy(alpha = 0.55f)).clickable { onModel() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Model", color = Muted, fontSize = 12.sp)
                    Text(modelText, color = White, fontSize = 14.sp, maxLines = 1)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Choose model", tint = Muted)
            }
            // Actions
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionPill("Edit", Icons.Filled.Edit, Modifier.weight(1f), onClick = onEdit)
                ActionPill("Test", Icons.Filled.Refresh, Modifier.weight(1f), enabled = !testing, onClick = onTest)
                ActionPill("Remove", Icons.Filled.Delete, Modifier.weight(1f), danger = true, onClick = onRemove)
            }
        }
    }

    @Composable
    private fun ActionPill(
        label: String,
        icon: ImageVector,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        danger: Boolean = false,
        onClick: () -> Unit,
    ) {
        val fg = if (!enabled) Muted else if (danger) Color(0xFFFF6B5E) else White
        Row(
            modifier.height(44.dp).clip(RoundedCornerShape(14.dp))
                .background(if (danger) Color(0x22FF6B5E) else Panel2)
                .clickable(enabled = enabled) { onClick() },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    // ---------------- Settings: status card ----------------

    @Composable
    private fun StatusCard(s: UiState) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Black)
                .border(1.5.dp, Orange, RoundedCornerShape(24.dp))
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.k_status_logo), null, modifier = Modifier.size(42.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (s.wake) "K is listening" else "K is resting", color = White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (s.wake) "Say “Hey K” anytime" else "Turn on Hey K below", color = Muted, fontSize = 13.sp)
                }
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (s.wake) Orange else Muted))
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatChip("AI", if (s.key.isBlank()) "No key" else if (s.aiOk) "Ready" else "Check", s.aiOk, Modifier.weight(1f))
                StatChip("Voice ID", if (s.trained && s.voiceLock) "On" else "Off", s.trained && s.voiceLock, Modifier.weight(1f))
                StatChip("Setup", "${s.setupDone}/${s.setupTotal}", s.setupDone == s.setupTotal, Modifier.weight(1f))
            }
            OutlinedButton(
                onClick = { startActivity(Intent(this@MainActivity, WakeTestActivity::class.java)) },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(46.dp),
                shape = RoundedCornerShape(50),
                border = androidx.compose.foundation.BorderStroke(1.dp, Orange),
            ) {
                Icon(Icons.Filled.PlayArrow, null, tint = White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Test “Hey K”", color = White, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    @Composable
    private fun StatChip(label: String, value: String, good: Boolean, modifier: Modifier) {
        Column(
            modifier.clip(RoundedCornerShape(14.dp)).background(Panel1).padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(value, color = if (good) Orange else White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(label, color = Muted, fontSize = 11.sp)
        }
    }

    @Composable
    private fun KeyDialog(
        initial: String,
        onDismiss: () -> Unit,
        onSave: (String) -> Unit,
        title: String = "AI API key",
        hint: String = "Paste a key from Groq (gsk_…), xAI Grok (xai-…), OpenAI (sk-…), OpenRouter (sk-or-…) or Gemini (AIza…).",
        saveLabel: String = "Save & test",
    ) {
        var value by remember { mutableStateOf(initial) }
        var show by remember { mutableStateOf(false) }
        val clipboard = LocalClipboardManager.current
        val provider = if (value.isBlank()) "" else GroqBrain.provider(value.trim()).name
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Panel1,
            title = { Text(title) },
            text = {
                Column {
                    Text(hint, color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        label = { Text("API key") },
                        singleLine = true,
                        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show", fontSize = 12.sp) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { clipboard.getText()?.text?.let { value = it.trim() } }) { Text("Paste") }
                        Spacer(Modifier.weight(1f))
                        if (provider.isNotBlank()) Text(provider, color = Orange, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onSave(value) },
                    enabled = value.trim().length > 10,
                    colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                ) { Text(saveLabel) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }

    @Composable
    private fun ModelDialog(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
        var models by remember { mutableStateOf<List<String>?>(null) }
        var error by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            models = try {
                GroqBrain.models(this@MainActivity)
            } catch (e: AiException) {
                error = e.reason; emptyList()
            } catch (e: Exception) {
                error = "Couldn't load models: ${e.message}"; emptyList()
            }
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Panel1,
            title = { Text("Choose a model") },
            text = {
                when {
                    models == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Orange, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp)); Text("Loading models…")
                    }
                    else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        item { ModelRow("Auto (recommended)", current == "auto") { onPick("auto") } }
                        items(models.orEmpty()) { m -> ModelRow(m, current == m) { onPick(m) } }
                        if (error.isNotBlank()) item { Text(error, color = Orange, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    }

    @Composable
    private fun ModelRow(name: String, selected: Boolean, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (selected) Orange else Panel2))
            Spacer(Modifier.width(10.dp))
            Text(name, fontSize = 14.sp)
        }
    }

    @Composable
    private fun PinDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
        var pin by remember { mutableStateOf("") }
        var pin2 by remember { mutableStateOf("") }
        val valid = pin.length in 4..16 && pin.all { it.isDigit() } && pin == pin2
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Panel1,
            title = { Text("Phone PIN") },
            text = {
                Column {
                    Text("Enter the number PIN you use to unlock this phone.", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pin, onValueChange = { v -> pin = v.filter { it.isDigit() }.take(16) },
                        label = { Text("PIN") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pin2, onValueChange = { v -> pin2 = v.filter { it.isDigit() }.take(16) },
                        label = { Text("Enter it again") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (pin2.isNotEmpty() && pin != pin2) Text("The two PINs don't match", color = Orange, fontSize = 13.sp)
                }
            },
            confirmButton = {
                Button(
                    onClick = { onSave(pin) }, enabled = valid,
                    colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

// ---------- Small building blocks ----------

@Composable
private fun GroupLabel(text: String) {
    Text(
        text.uppercase(),
        color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = 26.dp, bottom = 2.dp, start = 6.dp),
    )
}

@Composable
private fun Section(
    title: String,
    subtitle: String? = null,
    collapsible: Boolean = false,
    startOpen: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable(title) { mutableStateOf(!collapsible || startOpen) }
    val arrow by animateFloatAsState(if (open) 180f else 0f, tween(250), label = "arrow")
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Panel1),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).animateContentSize(tween(280, easing = FastOutSlowInEasing)),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                Modifier.fillMaxWidth().then(if (collapsible) Modifier.clickable { open = !open } else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, color = White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    if (subtitle != null) Text(subtitle, color = Muted, fontSize = 12.sp)
                }
                if (collapsible) {
                    Icon(Icons.Filled.KeyboardArrowDown, if (open) "Collapse" else "Expand", tint = Muted, modifier = Modifier.rotate(arrow))
                }
            }
            if (open) {
                Spacer(Modifier.height(6.dp))
                content()
            }
        }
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
