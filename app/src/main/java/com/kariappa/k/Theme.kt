package com.kariappa.k

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Night = Color(0xFF0F0D17)
val Panel1 = Color(0xFF1A1726)
val Panel2 = Color(0xFF252136)
val Amber = Color(0xFFFFB547)
val Violet = Color(0xFF8B7CFF)
val Ink = Color(0xFFEDEAF5)
val Muted = Color(0xFFA8A3BA)

@Composable
fun KTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Amber,
            onPrimary = Color(0xFF231500),
            secondary = Violet,
            onSecondary = Color.White,
            background = Night,
            onBackground = Ink,
            surface = Panel1,
            onSurface = Ink,
            surfaceVariant = Panel2,
            onSurfaceVariant = Muted,
            secondaryContainer = Panel2,
            onSecondaryContainer = Amber,
        ),
        content = content,
    )
}

/** K's glowing orb. Pulses while listening and grows with your voice level. */
@Composable
fun Orb(active: Boolean, thinking: Boolean, level: Float, size: Dp = 120.dp) {
    val inf = rememberInfiniteTransition(label = "orb")
    val pulse by inf.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(if (thinking) 380 else 900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    val lvl by animateFloatAsState(level, label = "level")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val base = this.size.minDimension / 2f * 0.6f
            val scale = when {
                thinking -> pulse
                active -> pulse + lvl * 0.3f
                else -> 1f
            }
            val r = base * scale
            drawCircle(
                brush = Brush.radialGradient(listOf(Amber.copy(alpha = 0.32f), Color.Transparent), center, r * 1.65f),
                radius = r * 1.65f,
            )
            drawCircle(
                brush = Brush.linearGradient(listOf(Amber, Violet), Offset.Zero, Offset(this.size.width, this.size.height)),
                radius = r,
            )
        }
        Text("K", color = Night, fontWeight = FontWeight.Black, fontSize = (size.value * 0.26f).sp)
    }
}
