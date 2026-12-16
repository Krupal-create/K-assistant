package com.kariappa.k

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.hypot

/**
 * The small floating K button that stays on top of every app.
 * Tap = talk to K. Long-press = open the K app. Drag to move; it snaps to the edge.
 */
class FloatingBubble(
    private val ctx: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val size = dp(56)
    private val ring = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(0xEE000000.toInt())
        setStroke(dp(2), 0xAAFFFFFF.toInt())
    }
    private var view: FrameLayout? = null
    private lateinit var lp: WindowManager.LayoutParams

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (view != null || !Settings.canDrawOverlays(ctx)) return
        val prefs = KPrefs(ctx)
        val dm = ctx.resources.displayMetrics

        val img = ImageView(ctx).apply {
            setImageResource(R.drawable.k_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val v = FrameLayout(ctx).apply {
            background = ring
            elevation = dp(8).toFloat()
            val pad = dp(13)
            setPadding(pad, pad, pad, pad)
            addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            contentDescription = "Talk to K"
        }

        lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (prefs.bubbleX >= 0) prefs.bubbleX else dm.widthPixels - size
            y = if (prefs.bubbleY >= 0) prefs.bubbleY else (dm.heightPixels * 0.4f).toInt()
        }

        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var moved = false; var downAt = 0L
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                    moved = false; downAt = SystemClock.uptimeMillis()
                    v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!moved && hypot(dx, dy) > slop) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (moved) snap(v)
                    else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        if (SystemClock.uptimeMillis() - downAt > 600) onLongPress() else onTap()
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(v, lp)
            view = v
        }
    }

    private fun snap(v: FrameLayout) {
        val dm = ctx.resources.displayMetrics
        lp.x = if (lp.x + size / 2 < dm.widthPixels / 2) 0 else dm.widthPixels - size
        lp.y = lp.y.coerceIn(dp(40), dm.heightPixels - size - dp(40))
        runCatching { wm.updateViewLayout(v, lp) }
        KPrefs(ctx).apply { bubbleX = lp.x; bubbleY = lp.y }
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    /** Orange ring while K is in ACTIVE mode (listening without "Hey K"). */
    fun setActive(active: Boolean) {
        ring.setStroke(dp(if (active) 3 else 2), if (active) 0xFFFF5402.toInt() else 0xAAFFFFFF.toInt())
        view?.alpha = if (active) 1f else 0.85f
    }
}
