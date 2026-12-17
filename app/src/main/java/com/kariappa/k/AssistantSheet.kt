package com.kariappa.k

import androidx.compose.animation.AnimatedVisibility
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
@Composable
fun BootScreen(onDone: () -> Unit) {
    var target by remember { mutableIntStateOf(0) }
    val spin = rememberInfiniteTransition(label = "boot")
    val a1 by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "a1")
    val a2 by spin.animateFloat(360f, 0f, infiniteRepeatable(tween(3600, easing = LinearEasing)), label = "a2")
    val pulse by spin.animateFloat(0.85f, 1.1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "p")
    val progress by animateFloatAsState(target / 100f, tween(120, easing = LinearEasing), label = "progress")

    LaunchedEffect(Unit) {
        // Smooth 0 → 100 %, a little faster at the start, like a real boot.
        while (target < 100) {
            delay(if (target < 70) 14L else 22L)
            target++
        }
        delay(250)
        onDone()
    }

    Column(
        Modifier.fillMaxSize().background(Black).padding(horizontal = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(230.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(
                    Brush.radialGradient(listOf(Orange.copy(alpha = 0.28f * pulse), Color.Transparent), center, r),
                    r, center,
                )
                for (k in 0 until 3) {
                    drawArc(
                        Orange, a1 + k * 120f, 70f, false,
                        topLeft = Offset(center.x - r * 0.92f, center.y - r * 0.92f),
                        size = Size(r * 1.84f, r * 1.84f),
                        style = Stroke(width = 5f, cap = StrokeCap.Round),
                    )
                }
                for (k in 0 until 24) {
                    drawArc(
                        White.copy(alpha = 0.55f), a2 + k * 15f, 6f, false,
                        topLeft = Offset(center.x - r * 0.72f, center.y - r * 0.72f),
                        size = Size(r * 1.44f, r * 1.44f),
                        style = Stroke(width = 3f),
                    )
                }
            }
            Image(
                painterResource(R.drawable.k_logo), contentDescription = "K",
                modifier = Modifier.size((80 * pulse).dp),
            )
        }
        Spacer(Modifier.height(40.dp))
        Text("$target%", color = White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        // Slider-style bar with a glowing knob at the end
        Box(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(6.dp).background(Panel2, RoundedCornerShape(3.dp)))
            Box(Modifier.fillMaxWidth(progress.coerceAtLeast(0.02f)).height(6.dp).background(Orange, RoundedCornerShape(3.dp)))
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val x = size.width * progress
                drawCircle(Orange.copy(alpha = 0.35f), 16f, Offset(x, size.height / 2))
                drawCircle(Orange, 9f, Offset(x, size.height / 2))
                drawCircle(White, 4f, Offset(x, size.height / 2))
            }
        }
    }
}
