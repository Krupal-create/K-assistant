package com.kariappa.k

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.delay
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** K's panel: stays at the bottom of the screen and keeps listening while you use apps. */
@Composable
fun PanelContent(onClose: () -> Unit) {
    val phase = KState.phase
    val mode = when (phase) {
        KState.Phase.LISTENING, KState.Phase.CONFIRM -> OrbMode.LISTENING
        KState.Phase.THINKING -> OrbMode.THINKING
        KState.Phase.SPEAKING -> OrbMode.SPEAKING
        KState.Phase.IDLE -> OrbMode.IDLE
    }
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(8.dp)
            .background(Black.copy(alpha = 0.96f), RoundedCornerShape(28.dp))
            .border(1.dp, Orange.copy(alpha = 0.4f), RoundedCornerShape(28.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .animateContentSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                when (phase) {
                    KState.Phase.LISTENING -> "Listening…"
                    KState.Phase.CONFIRM -> "Say yes or no"
                    KState.Phase.THINKING -> "Thinking…"
                    KState.Phase.SPEAKING -> "K"
                    KState.Phase.IDLE -> ""
                },
                color = Orange, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Close K", tint = Muted)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            JarvisOrb(
                mode = mode,
                level = KState.level,
                modifier = Modifier
                    .size(96.dp)
                    .clickable(remember { MutableInteractionSource() }, indication = null) { KBus.session?.talkAgain() },
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                if (KState.heard.isNotBlank()) {
                    Text(
                        KState.heard, color = White.copy(alpha = 0.6f), fontSize = 14.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (KState.reply.isNotBlank()) {
                    Box(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                        Text(KState.reply, color = White, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (KState.note.isNotBlank()) {
                    Text(KState.note, color = Orange.copy(alpha = 0.85f), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        AnimatedVisibility(KState.confirm != null, enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { KBus.session?.confirmYes() },
                    colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.width(120.dp).height(44.dp),
                ) { Text("Yes", fontWeight = FontWeight.Bold) }
                OutlinedButton(
                    onClick = { KBus.session?.confirmNo() },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.width(120.dp).height(44.dp),
                ) { Text("No", color = White) }
            }
        }
    }
}

/** Full-screen version, used on the lock screen (where the floating panel can't be drawn). */
@Composable
fun ListeningScreen(onClose: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { onClose() }
    ) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Box(Modifier.clickable(remember { MutableInteractionSource() }, indication = null) { }) {
                PanelContent(onClose = onClose)
            }
        }
    }
}

/** K's boot screen: the logo inside spinning rings and a percentage progress bar (no blank screen). */
/**
 * K's boot: scattered particles fly in and assemble into K's sphere while the
 * logo forms in the middle, orbit rings lock on, and a segmented bar fills to 100 %.
 * At 100 % a shockwave ring bursts out before the app appears.
 */
@Composable
fun BootScreen(onDone: () -> Unit) {
    var target by remember { mutableIntStateOf(0) }
    var burst by remember { mutableStateOf(false) }
    val clock = rememberInfiniteTransition(label = "boot")
    val t by clock.animateFloat(0f, 1000f, infiniteRepeatable(tween(1_000_000, easing = LinearEasing)), label = "t")
    val progress by animateFloatAsState(target / 100f, tween(140, easing = LinearEasing), label = "progress")
    val wave by animateFloatAsState(if (burst) 1f else 0f, tween(520, easing = FastOutSlowInEasing), label = "wave")

    // Particle home positions (sphere) and random start positions (scattered).
    val pts = remember {
        val n = 150
        val golden = Math.PI * (3 - Math.sqrt(5.0))
        val rnd = java.util.Random(7)
        List(n) { i ->
            val y = 1 - (i / (n - 1f)) * 2
            val rr = kotlin.math.sqrt(1 - y * y)
            val th = golden * i
            floatArrayOf(
                (kotlin.math.cos(th) * rr).toFloat(), y, (kotlin.math.sin(th) * rr).toFloat(),
                (rnd.nextFloat() * 2 - 1) * 3.2f, (rnd.nextFloat() * 2 - 1) * 3.2f,   // start x, y
                rnd.nextFloat() * 0.45f,                                               // arrival delay
            )
        }
    }
    val stars = remember {
        val rnd = java.util.Random(3)
        List(60) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), 0.3f + rnd.nextFloat() * 0.7f) }
    }

    LaunchedEffect(Unit) {
        while (target < 100) {
            delay(if (target < 70) 15L else 24L)
            target++
        }
        burst = true
        delay(480)
        onDone()
    }

    Box(Modifier.fillMaxSize().background(Black)) {
        // Drifting star dust
        Canvas(Modifier.fillMaxSize()) {
            stars.forEach { st ->
                val y = ((st[1] - t * 0.012f * st[2]) % 1f + 1f) % 1f
                drawCircle(White.copy(alpha = 0.10f + 0.25f * st[2]), 1.2f + st[2] * 1.6f, Offset(st[0] * size.width, y * size.height))
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 44.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(270.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2f
                    val base = r * 0.55f
                    // Glow grows as K comes online
                    drawCircle(
                        Brush.radialGradient(listOf(Orange.copy(alpha = 0.10f + 0.25f * progress), Color.Transparent), center, r),
                        r, center,
                    )
                    // Particles assembling into the sphere
                    val ay = t * 0.6f
                    val cY = kotlin.math.cos(ay); val sY = kotlin.math.sin(ay)
                    pts.forEachIndexed { i, p ->
                        val local = ((progress - p[5]) / 0.55f).coerceIn(0f, 1f)
                        val e = 1f - (1f - local) * (1f - local) * (1f - local)        // ease-out
                        val x1 = p[0] * cY + p[2] * sY
                        val z1 = -p[0] * sY + p[2] * cY
                        val hx = center.x + x1 * base
                        val hy = center.y + p[1] * base
                        val px = (center.x + p[3] * r) * (1 - e) + hx * e
                        val py = (center.y + p[4] * r) * (1 - e) + hy * e
                        val depth = (z1 * 0.5f + 0.5f).coerceIn(0f, 1f)
                        val c = if (i % 9 == 0) Orange else White
                        drawCircle(c.copy(alpha = (0.15f + 0.85f * e) * (0.35f + 0.65f * depth)), 1.4f + depth * 2.4f, Offset(px, py))
                    }
                    // Orbit rings with comets, locking on as progress grows
                    for (k in 0 until 2) {
                        val tilt = if (k == 0) 0.32f else 0.55f
                        val rot = if (k == 0) 20f else -35f
                        val ringR = r * (0.80f + 0.08f * k)
                        rotate(rot, center) {
                            drawOval(
                                Orange.copy(alpha = 0.18f + 0.35f * progress),
                                topLeft = Offset(center.x - ringR, center.y - ringR * tilt),
                                size = Size(ringR * 2, ringR * 2 * tilt),
                                style = Stroke(width = 2f),
                            )
                            val ang = t * (if (k == 0) 2.2f else -1.6f)
                            val cx = center.x + kotlin.math.cos(ang) * ringR
                            val cy = center.y + kotlin.math.sin(ang) * ringR * tilt
                            drawCircle(Orange.copy(alpha = 0.35f), 9f, Offset(cx, cy))
                            drawCircle(White, 3.5f, Offset(cx, cy))
                        }
                    }
                    // Shockwave at 100 %
                    if (wave > 0f) {
                        drawCircle(
                            Orange.copy(alpha = (1f - wave) * 0.9f), r * (0.4f + wave * 0.9f), center,
                            style = Stroke(width = 6f * (1f - wave) + 1f),
                        )
                        drawCircle(White.copy(alpha = (1f - wave) * 0.25f), r * (0.4f + wave * 0.9f), center)
                    }
                }
                // Logo forms in the centre
                val logoIn = ((progress - 0.25f) / 0.6f).coerceIn(0f, 1f)
                Image(
                    painterResource(R.drawable.k_logo), contentDescription = "K",
                    modifier = Modifier.size(78.dp)
                        .graphicsLayer {
                            val pop = 1f + 0.25f * kotlin.math.sin(wave * Math.PI.toFloat())
                            scaleX = (0.4f + 0.6f * logoIn) * pop
                            scaleY = (0.4f + 0.6f * logoIn) * pop
                            alpha = logoIn
                            rotationY = (1f - logoIn) * 90f
                        },
                )
            }
            Spacer(Modifier.height(34.dp))
            Text(
                "$target%", color = White, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
            Spacer(Modifier.height(16.dp))
            // Segmented bar: each block lights up, with a glowing head
            Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                val segs = 28
                val gap = 4.dp.toPx()
                val w = (size.width - gap * (segs - 1)) / segs
                val h = 8.dp.toPx()
                val y = (size.height - h) / 2
                val filled = progress * segs
                for (i in 0 until segs) {
                    val f = (filled - i).coerceIn(0f, 1f)
                    val x = i * (w + gap)
                    drawRoundRect(Panel2, Offset(x, y), Size(w, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
                    if (f > 0f) {
                        val shimmer = 0.75f + 0.25f * kotlin.math.sin(t * 6f - i * 0.5f)
                        drawRoundRect(
                            Orange.copy(alpha = f * shimmer), Offset(x, y), Size(w, h),
                            androidx.compose.ui.geometry.CornerRadius(h / 2),
                        )
                    }
                }
                val hx = (filled.coerceAtMost(segs.toFloat()) / segs) * size.width
                drawCircle(Orange.copy(alpha = 0.30f), 18f, Offset(hx, size.height / 2))
                drawCircle(White, 5f, Offset(hx, size.height / 2))
            }
        }
    }
}
