package com.kariappa.k

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Hair / look of each character. */
private enum class Hair { SIDE_PART, PONYTAIL, BALD_SIDES, SHORT, SWEPT, SPIKY, BEANIE, LONG, BOB }

private data class FaceSpec(
    val bg: Color,
    val outfit: Color,
    val skin: Color,
    val hair: Color,
    val style: Hair,
    val glasses: Boolean = false,
    val moustache: Boolean = false,
    val beard: Boolean = false,
    val bowTie: Boolean = false,
    val earrings: Boolean = false,
    val sleepyEyes: Boolean = false,
    val bigEyes: Boolean = false,
    val strongBrows: Boolean = false,
)

private val FACES = mapOf(
    // Phone-voice characters
    "jarvis" to FaceSpec(Color(0xFF1B2A41), Color(0xFF0F172A), Color(0xFFE8C4A0), Color(0xFF2B2B2B), Hair.SIDE_PART, glasses = true),
    "friday" to FaceSpec(Color(0xFFC2410C), Color(0xFF7C2D12), Color(0xFFF1C27D), Color(0xFFB3261E), Hair.PONYTAIL, bigEyes = true),
    "butler" to FaceSpec(Color(0xFF14532D), Color(0xFF111111), Color(0xFFEAC086), Color(0xFFBDBDBD), Hair.BALD_SIDES, moustache = true, bowTie = true),
    "natural" to FaceSpec(Color(0xFF3F3F46), Color(0xFF27272A), Color(0xFFD4A373), Color(0xFF5B3A1E), Hair.SHORT),
    // Grok characters
    "leo" to FaceSpec(Color(0xFF7C5C10), Color(0xFF3B2A06), Color(0xFFE0B589), Color(0xFFC89B2C), Hair.SWEPT, beard = true),
    "rex" to FaceSpec(Color(0xFF7F1D1D), Color(0xFF1F1F1F), Color(0xFFC68642), Color(0xFF151515), Hair.SPIKY, strongBrows = true),
    "sal" to FaceSpec(Color(0xFF115E59), Color(0xFF134E4A), Color(0xFFDDB892), Color(0xFF0B3B37), Hair.BEANIE, sleepyEyes = true),
    "ara" to FaceSpec(Color(0xFF5B21B6), Color(0xFF3B0764), Color(0xFFF0C8A0), Color(0xFF3D2314), Hair.LONG, earrings = true),
    "eve" to FaceSpec(Color(0xFF9D174D), Color(0xFF500724), Color(0xFFF5D0B5), Color(0xFF1F1F1F), Hair.BOB, bigEyes = true),
)

/**
 * A small animated character face for each of K's voices.
 * It blinks now and then, and moves its mouth while [talking].
 */
@Composable
fun CharacterFace(id: String, modifier: Modifier = Modifier, size: Dp = 56.dp, talking: Boolean = false) {
    val spec = FACES[id] ?: FACES.getValue("natural")
    val t = rememberInfiniteTransition(label = "face")
    val blink by t.animateFloat(
        initialValue = 1f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 3800
                1f at 0
                1f at 3550
                0.1f at 3650
                1f at 3800
            }
        ),
        label = "blink",
    )
    val mouth by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(170, easing = LinearEasing), RepeatMode.Reverse),
        label = "mouth",
    )
    Canvas(modifier.size(size)) { drawFace(spec, blink, if (talking) mouth else -1f) }
}

private fun DrawScope.drawFace(f: FaceSpec, blink: Float, mouthOpen: Float) {
    val w = size.minDimension
    fun x(v: Float) = v * w
    val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(0f, 0f, w, w)) }
    clipPath(circle) {
        drawRect(f.bg)
        // soft light from the top
        drawCircle(Color.White.copy(alpha = 0.08f), radius = x(0.42f), center = Offset(x(0.35f), x(0.22f)))

        // Shoulders
        drawOval(f.outfit, Offset(x(0.12f), x(0.80f)), Size(x(0.76f), x(0.50f)))
        // Neck
        drawRect(f.skin.darken(0.9f), Offset(x(0.43f), x(0.66f)), Size(x(0.14f), x(0.16f)))

        // Hair behind the head
        when (f.style) {
            Hair.LONG -> drawRoundRect(f.hair, Offset(x(0.22f), x(0.20f)), Size(x(0.56f), x(0.66f)), CornerRadius(x(0.25f)))
            Hair.PONYTAIL -> drawCircle(f.hair, x(0.11f), Offset(x(0.74f), x(0.30f)))
            Hair.BOB -> drawRoundRect(f.hair, Offset(x(0.23f), x(0.18f)), Size(x(0.54f), x(0.50f)), CornerRadius(x(0.22f)))
            else -> Unit
        }

        // Ears + head
        drawCircle(f.skin.darken(0.93f), x(0.05f), Offset(x(0.27f), x(0.48f)))
        drawCircle(f.skin.darken(0.93f), x(0.05f), Offset(x(0.73f), x(0.48f)))
        drawOval(f.skin, Offset(x(0.27f), x(0.21f)), Size(x(0.46f), x(0.52f)))

        // Hair on top
        when (f.style) {
            Hair.SIDE_PART -> {
                drawArc(f.hair, 180f, 180f, true, Offset(x(0.26f), x(0.18f)), Size(x(0.48f), x(0.26f)))
                drawRect(f.skin, Offset(x(0.30f), x(0.305f)), Size(x(0.40f), x(0.02f)))
                drawLine(f.skin.darken(0.8f), Offset(x(0.42f), x(0.19f)), Offset(x(0.40f), x(0.30f)), x(0.012f))
            }
            Hair.PONYTAIL -> drawArc(f.hair, 180f, 180f, true, Offset(x(0.26f), x(0.17f)), Size(x(0.48f), x(0.30f)))
            Hair.BALD_SIDES -> {
                drawOval(f.hair, Offset(x(0.25f), x(0.33f)), Size(x(0.07f), x(0.14f)))
                drawOval(f.hair, Offset(x(0.68f), x(0.33f)), Size(x(0.07f), x(0.14f)))
                drawCircle(Color.White.copy(alpha = 0.25f), x(0.04f), Offset(x(0.42f), x(0.27f)))
            }
            Hair.SHORT -> drawArc(f.hair, 175f, 190f, true, Offset(x(0.26f), x(0.18f)), Size(x(0.48f), x(0.24f)))
            Hair.SWEPT -> {
                val p = Path().apply {
                    moveTo(x(0.26f), x(0.36f))
                    cubicTo(x(0.24f), x(0.12f), x(0.70f), x(0.08f), x(0.76f), x(0.34f))
                    cubicTo(x(0.66f), x(0.24f), x(0.48f), x(0.24f), x(0.26f), x(0.36f))
                    close()
                }
                drawPath(p, f.hair)
            }
            Hair.SPIKY -> {
                val p = Path().apply {
                    moveTo(x(0.26f), x(0.34f))
                    lineTo(x(0.28f), x(0.16f)); lineTo(x(0.36f), x(0.24f))
                    lineTo(x(0.42f), x(0.10f)); lineTo(x(0.50f), x(0.22f))
                    lineTo(x(0.58f), x(0.09f)); lineTo(x(0.63f), x(0.23f))
                    lineTo(x(0.72f), x(0.15f)); lineTo(x(0.74f), x(0.34f))
                    quadraticTo(x(0.50f), x(0.24f), x(0.26f), x(0.34f))
                    close()
                }
                drawPath(p, f.hair)
            }
            Hair.BEANIE -> {
                drawArc(f.hair, 180f, 180f, true, Offset(x(0.24f), x(0.12f)), Size(x(0.52f), x(0.36f)))
                drawRoundRect(f.hair.lighten(1.5f), Offset(x(0.23f), x(0.27f)), Size(x(0.54f), x(0.07f)), CornerRadius(x(0.03f)))
                drawCircle(f.hair.lighten(1.5f), x(0.04f), Offset(x(0.50f), x(0.12f)))
            }
            Hair.LONG -> drawArc(f.hair, 180f, 180f, true, Offset(x(0.25f), x(0.17f)), Size(x(0.50f), x(0.30f)))
            Hair.BOB -> {
                drawArc(f.hair, 180f, 180f, true, Offset(x(0.25f), x(0.17f)), Size(x(0.50f), x(0.30f)))
                drawRect(f.hair, Offset(x(0.30f), x(0.30f)), Size(x(0.40f), x(0.05f))) // fringe
            }
        }

        // Brows
        val browW = if (f.strongBrows) x(0.022f) else x(0.012f)
        val browDrop = if (f.strongBrows) x(0.015f) else 0f
        drawLine(f.hair.darken(0.8f), Offset(x(0.35f), x(0.385f)), Offset(x(0.45f), x(0.385f) + browDrop), browW, StrokeCap.Round)
        drawLine(f.hair.darken(0.8f), Offset(x(0.55f), x(0.385f) + browDrop), Offset(x(0.65f), x(0.385f)), browW, StrokeCap.Round)

        // Eyes (blink squashes them)
        val eyeR = if (f.bigEyes) x(0.034f) else x(0.026f)
        val eyeH = eyeR * 2 * blink * (if (f.sleepyEyes) 0.55f else 1f)
        listOf(0.40f, 0.60f).forEach { ex ->
            drawOval(Color(0xFF1A1A1A), Offset(x(ex) - eyeR, x(0.44f) - eyeH / 2), Size(eyeR * 2, eyeH.coerceAtLeast(1f)))
            if (blink > 0.6f && !f.sleepyEyes) drawCircle(Color.White, eyeR * 0.35f, Offset(x(ex) + eyeR * 0.35f, x(0.44f) - eyeR * 0.35f))
        }
        if (f.sleepyEyes) {
            listOf(0.40f, 0.60f).forEach { ex ->
                drawLine(f.skin.darken(0.75f), Offset(x(ex) - eyeR * 1.2f, x(0.43f)), Offset(x(ex) + eyeR * 1.2f, x(0.43f)), x(0.012f), StrokeCap.Round)
            }
        }

        // Glasses
        if (f.glasses) {
            val g = Color(0xFF9FD3FF)
            val st = Stroke(x(0.012f))
            drawRoundRect(g, Offset(x(0.33f), x(0.40f)), Size(x(0.14f), x(0.09f)), CornerRadius(x(0.03f)), style = st)
            drawRoundRect(g, Offset(x(0.53f), x(0.40f)), Size(x(0.14f), x(0.09f)), CornerRadius(x(0.03f)), style = st)
            drawLine(g, Offset(x(0.47f), x(0.44f)), Offset(x(0.53f), x(0.44f)), x(0.012f))
        }

        // Nose
        drawLine(f.skin.darken(0.8f), Offset(x(0.50f), x(0.47f)), Offset(x(0.485f), x(0.54f)), x(0.012f), StrokeCap.Round)

        // Beard
        if (f.beard) {
            val p = Path().apply {
                moveTo(x(0.29f), x(0.52f))
                quadraticTo(x(0.31f), x(0.76f), x(0.50f), x(0.77f))
                quadraticTo(x(0.69f), x(0.76f), x(0.71f), x(0.52f))
                quadraticTo(x(0.50f), x(0.64f), x(0.29f), x(0.52f))
                close()
            }
            drawPath(p, f.hair)
        }

        // Mouth: smile when quiet, opens and closes while talking
        val mouthColor = Color(0xFF5A1E1E)
        if (mouthOpen >= 0f) {
            val h = x(0.015f) + x(0.045f) * mouthOpen
            drawOval(mouthColor, Offset(x(0.44f), x(0.605f) - h / 2), Size(x(0.12f), h))
        } else {
            drawArc(
                mouthColor, 20f, 140f, false, Offset(x(0.43f), x(0.55f)), Size(x(0.14f), x(0.08f)),
                style = Stroke(x(0.014f), cap = StrokeCap.Round),
            )
        }

        // Moustache
        if (f.moustache) {
            drawOval(f.hair.darken(0.7f), Offset(x(0.40f), x(0.555f)), Size(x(0.10f), x(0.035f)))
            drawOval(f.hair.darken(0.7f), Offset(x(0.50f), x(0.555f)), Size(x(0.10f), x(0.035f)))
        }

        // Earrings
        if (f.earrings) {
            drawCircle(Color(0xFFFFC94D), x(0.02f), Offset(x(0.27f), x(0.56f)))
            drawCircle(Color(0xFFFFC94D), x(0.02f), Offset(x(0.73f), x(0.56f)))
        }

        // Collar / bow tie
        if (f.bowTie) {
            drawRect(Color.White, Offset(x(0.42f), x(0.80f)), Size(x(0.16f), x(0.10f)))
            val bow = Path().apply {
                moveTo(x(0.50f), x(0.84f)); lineTo(x(0.41f), x(0.80f)); lineTo(x(0.41f), x(0.88f)); close()
                moveTo(x(0.50f), x(0.84f)); lineTo(x(0.59f), x(0.80f)); lineTo(x(0.59f), x(0.88f)); close()
            }
            drawPath(bow, Color(0xFF111111))
        }
    }
}

private fun Color.darken(f: Float) = Color(red * f, green * f, blue * f, alpha)
private fun Color.lighten(f: Float) = Color((red * f).coerceAtMost(1f), (green * f).coerceAtMost(1f), (blue * f).coerceAtMost(1f), alpha)
