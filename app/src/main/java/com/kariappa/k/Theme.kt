package com.kariappa.k

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

// Colours taken from the K logo
val Black = Color(0xFF000000)
val Panel1 = Color(0xFF111114)
val Panel2 = Color(0xFF1E1E24)
val Orange = Color(0xFFFF5402)
val White = Color(0xFFFFFFFF)
val Muted = Color(0xFF9A9AA6)

@Composable
fun KTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Orange,
            onPrimary = White,
            secondary = White,
            onSecondary = Black,
            background = Black,
            onBackground = White,
            surface = Panel1,
            onSurface = White,
            surfaceVariant = Panel2,
            onSurfaceVariant = Muted,
            secondaryContainer = Panel2,
            onSecondaryContainer = Orange,
        ),
        content = content,
    )
}

enum class OrbMode { IDLE, LISTENING, THINKING, SPEAKING }

private class Pt(val x: Float, val y: Float, val z: Float)

private fun fibonacciSphere(n: Int): List<Pt> {
    val golden = PI * (3 - sqrt(5.0))
    return List(n) { i ->
        val y = 1 - (i / (n - 1f)) * 2
        val r = sqrt(1 - y * y)
        val t = golden * i
        Pt((cos(t) * r).toFloat(), y, (sin(t) * r).toFloat())
    }
}

private fun links(pts: List<Pt>, k: Int): List<Pair<Int, Int>> {
    val out = HashSet<Pair<Int, Int>>()
    for (i in pts.indices) {
        pts.indices.filter { it != i }
            .sortedBy { j -> val dx = pts[i].x - pts[j].x; val dy = pts[i].y - pts[j].y; val dz = pts[i].z - pts[j].z; dx * dx + dy * dy + dz * dz }
            .take(k)
            .forEach { j -> out += if (i < j) i to j else j to i }
    }
    // A few long "threads" across the sphere, like the reference image
    for (i in pts.indices step 9) out += i to (pts.size - 1 - i)
    return out.toList()
}

/**
 * K's listening visual: a rotating sphere of connected points crossed by a
 * light beam. It swells with your voice, spins fast while thinking and
 * pulses while K speaks.
 */
@Composable
fun JarvisOrb(mode: OrbMode, level: Float, modifier: Modifier = Modifier) {
    val pts = remember { fibonacciSphere(150) }
    val lines = remember { links(pts, 3) }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) t += (now - last) / 1_000_000_000f
                last = now
            }
        }
    }
    val lvl by animateFloatAsState(level, tween(120), label = "lvl")

    Canvas(modifier) {
        val c = center
        val base = size.minDimension * 0.33f
        val spin = when (mode) {
            OrbMode.THINKING -> 1.8f
            OrbMode.LISTENING -> 0.45f + lvl
            else -> 0.3f
        }
        val energy = when (mode) {
            OrbMode.LISTENING -> 0.05f + lvl * 0.3f
            OrbMode.SPEAKING -> 0.06f + 0.06f * (0.5f + 0.5f * sin(t * 11f))
            OrbMode.THINKING -> 0.08f
            OrbMode.IDLE -> 0.02f
        }
        val ay = t * spin
        val ax = 0.4f + 0.15f * sin(t * 0.3f)
        val cy = cos(ay); val sy = sin(ay); val cx = cos(ax); val sx = sin(ax)

        // Project points
        val px = FloatArray(pts.size); val py = FloatArray(pts.size); val pz = FloatArray(pts.size)
        pts.forEachIndexed { i, p ->
            val wob = 1f + energy * sin(t * 4f + i * 0.9f)
            val x1 = p.x * cy + p.z * sy
            val z1 = -p.x * sy + p.z * cy
            val y2 = p.y * cx - z1 * sx
            val z2 = p.y * sx + z1 * cx
            val r = base * wob
            px[i] = c.x + x1 * r; py[i] = c.y + y2 * r; pz[i] = z2
        }

        // Glow
        val glowA = when (mode) { OrbMode.IDLE -> 0.10f; OrbMode.THINKING -> 0.28f; else -> 0.18f + lvl * 0.25f }
        drawCircle(Brush.radialGradient(listOf(Orange.copy(alpha = glowA), Color.Transparent), c, base * 1.7f), base * 1.7f, c)

        // Light beam across the middle (the horizontal streak)
        val beamAmp = base * (0.04f + energy * 0.9f)
        for (k in 0 until 4) {
            val path = Path()
            val steps = 90
            for (s in 0..steps) {
                val u = s / steps.toFloat() * 2f - 1f            // -1..1
                val x = c.x + u * size.width * 0.5f
                val env = exp(-(u * u) * 6f)
                val y = c.y + sin(u * 14f + t * (5f + k) + k) * beamAmp * env * (1f - k * 0.18f)
                if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, (if (k == 0) Orange else White).copy(alpha = 0.55f - k * 0.1f), style = Stroke(width = if (k == 0) 2.2f else 1.2f))
        }

        // Threads
        for ((a, b) in lines) {
            val depth = ((pz[a] + pz[b]) * 0.25f + 0.5f).coerceIn(0f, 1f)
            drawLine(White.copy(alpha = 0.05f + depth * 0.28f), Offset(px[a], py[a]), Offset(px[b], py[b]), strokeWidth = 1f)
        }
        // Points
        for (i in pts.indices) {
            val depth = (pz[i] * 0.5f + 0.5f).coerceIn(0f, 1f)
            val col = if (i % 11 == 0) Orange else White
            drawCircle(col.copy(alpha = 0.25f + depth * 0.75f), 1.2f + depth * 2.2f, Offset(px[i], py[i]))
        }
    }
}
