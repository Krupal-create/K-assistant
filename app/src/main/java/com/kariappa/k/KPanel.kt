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
        root?.let { runCatching { wm.removeView(it) } }
        root = null
    }

    // ---------------- Layout ----------------

    @SuppressLint("SetTextI18n")
    private fun build(): View {
        val orange = 0xFFFF5402.toInt()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = px(28).toFloat()
                setColor(0xF5000000.toInt())
                setStroke(px(1), 0x66FF5402)
            }
            setPadding(px(16), px(10), px(16), px(12))
        }

        // Header: logo · status · close
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(ctx).apply { setImageResource(R.drawable.k_logo) }, LinearLayout.LayoutParams(px(20), px(20)))
        status = TextView(ctx).apply {
            setTextColor(orange); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setPadding(px(10), 0, 0, 0)
        }
        header.addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val close = TextView(ctx).apply {
            text = "✕"; setTextColor(0xFF9A9AA6.toInt()); textSize = 18f
            setPadding(px(12), px(4), px(4), px(4))
            setOnClickListener { KBus.session?.end() }
            contentDescription = "Close K"
        }
        header.addView(close)
        card.addView(header)

        // Body: sphere · texts
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        orb = OrbView(ctx).apply { setOnClickListener { KBus.session?.talkAgain() } }
        body.addView(orb, LinearLayout.LayoutParams(px(96), px(96)))
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(8), 0, 0, 0)
        }
        heard = TextView(ctx).apply {
            setTextColor(0x99FFFFFF.toInt()); textSize = 14f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        reply = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 16f; setLineSpacing(0f, 1.15f)
        }
        val replyScroll = object : ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(px(170), View.MeasureSpec.AT_MOST))
            }
        }.apply { addView(reply) }
        note = TextView(ctx).apply { setTextColor(0xD9FF5402.toInt()); textSize = 12f }
        texts.addView(heard)
        texts.addView(replyScroll)
        texts.addView(note)
        body.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(body)

        // Yes / No
        confirmRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(8), 0, 0)
            visibility = View.GONE
        }
        fun pill(label: String, filled: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
            text = label; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = px(50).toFloat()
                if (filled) setColor(orange) else { setColor(Color.TRANSPARENT); setStroke(px(1), Color.WHITE) }
            }
            setOnClickListener { onClick() }
        }
        val pillLp = { LinearLayout.LayoutParams(px(120), px(44)).apply { setMargins(px(6), 0, px(6), 0) } }
        confirmRow.addView(pill("Yes", true) { KBus.session?.confirmYes() }, pillLp())
        confirmRow.addView(pill("No", false) { KBus.session?.confirmNo() }, pillLp())
        card.addView(confirmRow)

        return FrameLayout(ctx).apply {
            setPadding(px(8), px(8), px(8), px(8) + navBarHeight())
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

    private fun tick() {
        val r = root ?: return
        val loc = IntArray(2)
        r.getLocationOnScreen(loc)
        if (r.height > 0) topOnScreen = loc[1] + px(8)
        val phase = KState.phase
        orb.mode = when (phase) {
            KState.Phase.LISTENING, KState.Phase.CONFIRM -> OrbMode.LISTENING
            KState.Phase.THINKING -> OrbMode.THINKING
            KState.Phase.SPEAKING -> OrbMode.SPEAKING
            KState.Phase.IDLE -> OrbMode.IDLE
        }
        orb.level = KState.level
        val key = "$phase|${KState.heard}|${KState.reply}|${KState.note}|${KState.confirm}"
        if (key != last) {
            last = key
            status.text = when (phase) {
                KState.Phase.LISTENING -> "Listening…"
                KState.Phase.CONFIRM -> "Say yes or no"
                KState.Phase.THINKING -> "Thinking…"
                KState.Phase.SPEAKING -> "K"
                KState.Phase.IDLE -> ""
            }
            heard.text = KState.heard
            heard.visibility = if (KState.heard.isBlank()) View.GONE else View.VISIBLE
            reply.text = KState.reply
            note.text = KState.note
            note.visibility = if (KState.note.isBlank()) View.GONE else View.VISIBLE
            confirmRow.visibility = if (KState.confirm != null) View.VISIBLE else View.GONE
        }
        main.postDelayed({ tick() }, 60)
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
