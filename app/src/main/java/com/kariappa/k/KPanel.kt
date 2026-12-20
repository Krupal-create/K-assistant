package com.kariappa.k

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * K's panel at the bottom of the screen, drawn ON TOP of whatever app you're using.
 * The app underneath stays active, so K can search, tap and type in it.
 * Built with plain Android views (very reliable in floating windows).
 */
class KPanel(private val ctx: Context) {
    companion object {
        /** Top edge of K's panel on screen (px), or 0 when hidden. Gestures stay above it. */
        @Volatile
        var topOnScreen = 0
            private set
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val dp = ctx.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private var root: View? = null
    private lateinit var status: TextView
    private lateinit var heard: TextView
    private lateinit var reply: TextView
    private lateinit var note: TextView
    private lateinit var confirmRow: LinearLayout
    private lateinit var orb: OrbView

    private lateinit var card: LinearLayout
    private lateinit var statusDot: View
    private lateinit var edge: EdgeLightView
    private lateinit var wave: WaveView
    private lateinit var dots: ThinkingDots
    private var dotPulse: android.animation.ObjectAnimator? = null
    private var typer: android.animation.ValueAnimator? = null

    val isShown get() = root != null

    /** Returns false if the panel can't be shown (no overlay permission or an error). */
    fun show(): Boolean {
        if (root != null) return true
        if (!Settings.canDrawOverlays(ctx)) return false
        return try {
            val view = build()
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.BOTTOM }
            wm.addView(view, lp)
            root = view
            animateIn()
            tick()
            true
        } catch (e: Throwable) {
            Log.e("K", "Panel failed", e)
            WakeWordService.lastError = "K's panel couldn't be shown: ${e.javaClass.simpleName}"
            root = null
            false
        }
    }

    fun hide() {
        topOnScreen = 0
        main.removeCallbacksAndMessages(null)
        dotPulse?.cancel(); typer?.cancel()
        val v = root ?: return
        root = null
        // Slide down and fade, then remove.
        runCatching {
            card.animate().cancel()
            card.animate()
                .translationY(card.height.toFloat() + px(40))
                .alpha(0f).scaleX(0.96f).scaleY(0.96f)
                .setDuration(240)
                .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
                .withEndAction { runCatching { wm.removeView(v) } }
                .start()
        }.onFailure { runCatching { wm.removeView(v) } }
        // Safety: make sure it's gone even if the animation never ends.
        Handler(Looper.getMainLooper()).postDelayed({ if (v.isAttachedToWindow) runCatching { wm.removeView(v) } }, 600)
    }

    /**
     * The popup grows up out of the bottom-centre (where K's button is), with a soft overshoot,
     * then its parts float in one after another and the sphere pops to life.
     */
    private fun animateIn() {
        card.alpha = 0f
        card.scaleX = 0.35f; card.scaleY = 0.2f
        card.translationY = px(60).toFloat()
        val parts = (0 until card.childCount).map { card.getChildAt(it) }
        parts.forEach { it.alpha = 0f; it.translationY = px(18).toFloat() }
        orb.scaleX = 0.2f; orb.scaleY = 0.2f; orb.rotation = -90f

        card.post {
            card.pivotX = card.width / 2f
            card.pivotY = card.height.toFloat()
            card.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(560)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.2f))
                .start()
            parts.forEachIndexed { i, v ->
                v.animate().alpha(1f).translationY(0f)
                    .setStartDelay(180L + i * 70L).setDuration(380)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                    .start()
            }
            orb.animate().scaleX(1f).scaleY(1f).rotation(0f)
                .setStartDelay(260).setDuration(700)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.4f))
                .start()
        }
    }

    // ---------------- Layout ----------------

    @SuppressLint("SetTextI18n")
    private fun build(): View {
        val orange = 0xFFFF5402.toInt()
        card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFA16110E.toInt(), 0xFA070707.toInt(), 0xFC000000.toInt()),
            ).apply {
                cornerRadius = px(30).toFloat()
                setStroke(px(1), 0x55FF5402)
            }
            setPadding(px(18), px(6), px(18), px(16))
            clipToOutline = true
            elevation = px(12).toFloat()
        }

        // Light that runs along the top edge (moves faster while thinking)
        edge = EdgeLightView(ctx)
        card.addView(edge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(3)).apply {
            setMargins(px(30), 0, px(30), px(8))
        })

        // Header: logo · status chip · close
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(ctx).apply { setImageResource(R.drawable.k_logo) }, LinearLayout.LayoutParams(px(22), px(22)))
        val chip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { cornerRadius = px(50).toFloat(); setColor(0x22FF5402) }
            setPadding(px(10), px(4), px(12), px(4))
        }
        statusDot = View(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(orange) }
        }
        chip.addView(statusDot, LinearLayout.LayoutParams(px(7), px(7)))
        status = TextView(ctx).apply {
            setTextColor(orange); textSize = 13f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.04f
            setPadding(px(7), 0, 0, 0)
        }
        chip.addView(status)
        header.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(px(10), 0, 0, 0)
        })
        header.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        val close = TextView(ctx).apply {
            text = "✕"; setTextColor(0xFFBDBDC6.toInt()); textSize = 14f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x1FFFFFFF) }
            setOnClickListener {
                animate().rotation(90f).setDuration(180).start()
                KBus.session?.end()
            }
            contentDescription = "Close K"
        }
        header.addView(close, LinearLayout.LayoutParams(px(32), px(32)))
        card.addView(header)

        // Body: sphere · texts
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(6), 0, 0)
        }
        orb = OrbView(ctx).apply { setOnClickListener { KBus.session?.talkAgain() } }
        body.addView(orb, LinearLayout.LayoutParams(px(100), px(100)))
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(10), 0, 0, 0)
            layoutTransition = android.animation.LayoutTransition().apply { setDuration(220) }
        }
        heard = TextView(ctx).apply {
            setTextColor(0xB3FFFFFF.toInt()); textSize = 14f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif", Typeface.ITALIC)
        }
        reply = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 17f; setLineSpacing(0f, 1.18f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val replyScroll = object : ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(px(190), View.MeasureSpec.AT_MOST))
            }
        }.apply { addView(reply); isVerticalScrollBarEnabled = false }
        wave = WaveView(ctx)
        dots = ThinkingDots(ctx)
        note = TextView(ctx).apply {
            setTextColor(0xE6FF5402.toInt()); textSize = 12f
            setPadding(px(10), px(4), px(10), px(4))
            background = GradientDrawable().apply { cornerRadius = px(10).toFloat(); setColor(0x1AFF5402) }
        }
        texts.addView(heard)
        texts.addView(replyScroll)
        texts.addView(wave, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(34)).apply { topMargin = px(4) })
        texts.addView(dots, LinearLayout.LayoutParams(px(64), px(22)).apply { topMargin = px(4) })
        texts.addView(note, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) })
        body.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(body)

        // Yes / No
        confirmRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(12), 0, 0)
            visibility = View.GONE
        }
        fun pill(label: String, filled: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
            text = label; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = px(50).toFloat()
                if (filled) setColor(orange) else { setColor(0x14FFFFFF); setStroke(px(1), 0x66FFFFFF) }
            }
            setOnClickListener {
                animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).withEndAction {
                    animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    onClick()
                }.start()
            }
        }
        val pillLp = { LinearLayout.LayoutParams(0, px(46), 1f).apply { setMargins(px(6), 0, px(6), 0) } }
        confirmRow.addView(pill("No", false) { KBus.session?.confirmNo() }, pillLp())
        confirmRow.addView(pill("Yes", true) { KBus.session?.confirmYes() }, pillLp())
        card.addView(confirmRow)

        return FrameLayout(ctx).apply {
            setPadding(px(10), px(16), px(10), px(10) + navBarHeight())
            clipChildren = false
            clipToPadding = false
            addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }
    }

    private fun navBarHeight(): Int {
        @SuppressLint("InternalInsetResource", "DiscouragedApi")
        val id = ctx.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    }

    // ---------------- Keeping it in sync with K ----------------

    private var last = ""
    private var lastPhase: KState.Phase? = null
    private var lastReply = ""
    private var lastHeard = ""

    private fun tick() {
        val r = root ?: return
        val loc = IntArray(2)
        r.getLocationOnScreen(loc)
        if (r.height > 0) topOnScreen = loc[1] + px(16)
        val phase = KState.phase
        orb.mode = when (phase) {
            KState.Phase.LISTENING, KState.Phase.CONFIRM -> OrbMode.LISTENING
            KState.Phase.THINKING -> OrbMode.THINKING
            KState.Phase.SPEAKING -> OrbMode.SPEAKING
            KState.Phase.IDLE -> OrbMode.IDLE
        }
        orb.level = KState.level
        wave.level = KState.level
        edge.mode = orb.mode
        val key = "$phase|${KState.heard}|${KState.reply}|${KState.note}|${KState.confirm}"
        if (key != last) {
            last = key
            if (phase != lastPhase) {
                lastPhase = phase
                fadeSwap(status) {
                    status.text = when (phase) {
                        KState.Phase.LISTENING -> "Listening"
                        KState.Phase.CONFIRM -> "Say yes or no"
                        KState.Phase.THINKING -> "Thinking"
                        KState.Phase.SPEAKING -> "Speaking"
                        KState.Phase.IDLE -> "Ready"
                    }
                }
                pulseDot(phase == KState.Phase.LISTENING || phase == KState.Phase.CONFIRM || phase == KState.Phase.THINKING)
                wave.visibility = if (phase == KState.Phase.LISTENING || phase == KState.Phase.CONFIRM) View.VISIBLE else View.GONE
                dots.visibility = if (phase == KState.Phase.THINKING) View.VISIBLE else View.GONE
            }
            if (KState.heard != lastHeard) {
                lastHeard = KState.heard
                heard.visibility = if (KState.heard.isBlank()) View.GONE else View.VISIBLE
                heard.text = if (KState.heard.isBlank()) "" else "“${KState.heard}”"
            }
            if (KState.reply != lastReply) {
                lastReply = KState.reply
                typeOut(KState.reply)
            }
            note.text = KState.note
            note.visibility = if (KState.note.isBlank()) View.GONE else View.VISIBLE
            val showConfirm = KState.confirm != null
            if (showConfirm && confirmRow.visibility != View.VISIBLE) {
                confirmRow.visibility = View.VISIBLE
                for (i in 0 until confirmRow.childCount) {
                    val c = confirmRow.getChildAt(i)
                    c.scaleX = 0.6f; c.scaleY = 0.6f; c.alpha = 0f
                    c.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(60L * i).setDuration(320)
                        .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
                }
            } else if (!showConfirm) confirmRow.visibility = View.GONE
        }
        main.postDelayed({ tick() }, 50)
    }

    /** Fade a view out, change it, fade it back in with a small lift. */
    private fun fadeSwap(v: View, change: () -> Unit) {
        v.animate().cancel()
        v.animate().alpha(0f).translationY(-px(4).toFloat()).setDuration(110).withEndAction {
            change()
            v.translationY = px(4).toFloat()
            v.animate().alpha(1f).translationY(0f).setDuration(200).start()
        }.start()
    }

    private fun pulseDot(on: Boolean) {
        dotPulse?.cancel()
        statusDot.alpha = 1f
        if (!on) return
        dotPulse = android.animation.ObjectAnimator.ofFloat(statusDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 650
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            start()
        }
    }

    /** K's reply appears word by word, like it's being spoken. */
    private fun typeOut(text: String) {
        typer?.cancel()
        if (text.isBlank()) { reply.text = ""; return }
        reply.alpha = 1f
        val dur = (text.length * 14L).coerceIn(250L, 1400L)
        typer = android.animation.ValueAnimator.ofInt(0, text.length).apply {
            duration = dur
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { reply.text = text.substring(0, it.animatedValue as Int) }
            start()
        }
    }
}

/** A thin light that sweeps along the top of the panel. */
class EdgeLightView(ctx: Context) : View(ctx) {
    var mode: OrbMode = OrbMode.IDLE
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val start = SystemClock.uptimeMillis()
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        val speed = when (mode) { OrbMode.THINKING -> 1.6f; OrbMode.SPEAKING -> 0.9f; OrbMode.LISTENING -> 0.6f; else -> 0.35f }
        val w = width.toFloat(); val h = height.toFloat()
        val pos = ((t * speed) % 1f) * (w * 1.6f) - w * 0.3f
        paint.shader = android.graphics.LinearGradient(
            pos - w * 0.3f, 0f, pos + w * 0.3f, 0f,
            intArrayOf(Color.TRANSPARENT, 0xFFFF5402.toInt(), Color.WHITE, 0xFFFF5402.toInt(), Color.TRANSPARENT),
            floatArrayOf(0f, 0.35f, 0.5f, 0.65f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(0f, 0f, w, h, h, h, paint)
        postInvalidateOnAnimation()
    }
}

/** Live voice bars while K listens. */
class WaveView(ctx: Context) : View(ctx) {
    var level = 0f
    private val bars = 28
    private val hist = FloatArray(bars)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var lastPush = 0L
    private val start = SystemClock.uptimeMillis()
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        if (now - lastPush > 45) {
            lastPush = now
            System.arraycopy(hist, 1, hist, 0, bars - 1)
            hist[bars - 1] = level.coerceIn(0f, 1f)
        }
        val t = (now - start) / 1000f
        val gap = width / bars.toFloat()
        paint.strokeWidth = gap * 0.5f
        val cy = height / 2f
        for (i in 0 until bars) {
            val idle = 0.08f + 0.05f * kotlin.math.sin(t * 3f + i * 0.5f)
            val v = maxOf(idle, hist[i])
            val half = (height * 0.45f) * v
            val fade = 0.35f + 0.65f * (i / (bars - 1f))
            paint.color = if (hist[i] > 0.2f) 0xFFFF5402.toInt() else Color.WHITE
            paint.alpha = (fade * 255).toInt()
            val x = gap * i + gap / 2
            canvas.drawLine(x, cy - half, x, cy + half, paint)
        }
        postInvalidateOnAnimation()
    }
}

/** Three bouncing dots while K is thinking. */
class ThinkingDots(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val start = SystemClock.uptimeMillis()
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        val r = height * 0.16f
        for (i in 0 until 3) {
            val ph = t * 6f - i * 0.7f
            val up = maxOf(0f, kotlin.math.sin(ph))
            paint.color = if (i == 1) Color.WHITE else 0xFFFF5402.toInt()
            paint.alpha = (110 + 145 * up).toInt()
            canvas.drawCircle(r * 1.5f + i * r * 3.6f, height * 0.6f - up * height * 0.3f, r, paint)
        }
        postInvalidateOnAnimation()
    }
}

/** The particle sphere, drawn with plain Canvas (same look as the sphere in the app). */
class OrbView(ctx: Context) : View(ctx) {
    var mode: OrbMode = OrbMode.IDLE
    var level: Float = 0f

    private class P(val x: Float, val y: Float, val z: Float)

    private val pts: List<P> = run {
        val n = 110
        val golden = PI * (3 - sqrt(5.0))
        List(n) { i ->
            val y = 1 - (i / (n - 1f)) * 2
            val r = sqrt(1 - y * y)
            val t = golden * i
            P((cos(t) * r).toFloat(), y, (sin(t) * r).toFloat())
        }
    }
    private val links: List<Pair<Int, Int>> = run {
        val out = HashSet<Pair<Int, Int>>()
        for (i in pts.indices) {
            pts.indices.filter { it != i }
                .sortedBy { j -> val dx = pts[i].x - pts[j].x; val dy = pts[i].y - pts[j].y; val dz = pts[i].z - pts[j].z; dx * dx + dy * dy + dz * dz }
                .take(3).forEach { j -> out += if (i < j) i to j else j to i }
        }
        out.toList()
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.2f; color = Color.WHITE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val start = SystemClock.uptimeMillis()
    private var smooth = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        smooth += (level - smooth) * 0.25f
        val cx = width / 2f; val cy = height / 2f
        val base = minOf(width, height) * 0.34f
        val spin = when (mode) { OrbMode.THINKING -> 1.8f; OrbMode.LISTENING -> 0.45f + smooth; else -> 0.3f }
        val energy = when (mode) {
            OrbMode.LISTENING -> 0.05f + smooth * 0.3f
            OrbMode.SPEAKING -> 0.06f + 0.06f * (0.5f + 0.5f * sin(t * 11f))
            OrbMode.THINKING -> 0.08f
            OrbMode.IDLE -> 0.02f
        }
        val glowA = when (mode) { OrbMode.IDLE -> 0.12f; OrbMode.THINKING -> 0.3f; else -> 0.2f + smooth * 0.25f }
        glow.shader = RadialGradient(cx, cy, base * 1.6f, Color.argb((glowA * 255).toInt(), 255, 84, 2), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, base * 1.6f, glow)

        val ay = t * spin; val ax = 0.4f
        val cY = cos(ay); val sY = sin(ay); val cX = cos(ax); val sX = sin(ax)
        val px = FloatArray(pts.size); val py = FloatArray(pts.size); val pz = FloatArray(pts.size)
        pts.forEachIndexed { i, p ->
            val wob = 1f + energy * sin(t * 4f + i * 0.9f)
            val x1 = p.x * cY + p.z * sY
            val z1 = -p.x * sY + p.z * cY
            val y2 = p.y * cX - z1 * sX
            val z2 = p.y * sX + z1 * cX
            px[i] = cx + x1 * base * wob; py[i] = cy + y2 * base * wob; pz[i] = z2
        }
        for ((a, b) in links) {
            val depth = ((pz[a] + pz[b]) * 0.25f + 0.5f).coerceIn(0f, 1f)
            line.alpha = ((0.06f + depth * 0.3f) * 255).toInt()
            canvas.drawLine(px[a], py[a], px[b], py[b], line)
        }
        for (i in pts.indices) {
            val depth = (pz[i] * 0.5f + 0.5f).coerceIn(0f, 1f)
            dot.color = if (i % 11 == 0) 0xFFFF5402.toInt() else Color.WHITE
            dot.alpha = ((0.3f + depth * 0.7f) * 255).toInt()
            canvas.drawCircle(px[i], py[i], (1.1f + depth * 2f) * resources.displayMetrics.density * 0.6f, dot)
        }
        postInvalidateOnAnimation()
    }
}
