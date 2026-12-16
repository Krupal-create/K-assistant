package com.kariappa.k

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.max

/** Carries out on-screen commands inside whatever app is open, using [KAccessibilityService]. */
object ScreenControl {

    private val main = Handler(Looper.getMainLooper())

    val enabled: Boolean get() = KAccessibilityService.instance != null

    fun isScreenCommand(c: Command) =
        c is Command.Global || c is Command.Scroll || c is Command.Tap || c is Command.TypeText || c is Command.SearchInApp

    /** The app you're using right now, or null if you're on the home screen / in K. */
    fun currentApp(ctx: Context): String? {
        val p = KAccessibilityService.lastPackage ?: return null
        if (p == ctx.packageName || p == launcherPackage(ctx)) return null
        return p
    }

    private fun launcherPackage(ctx: Context): String? = runCatching {
        ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
    }.getOrNull()

    /** "search X" while inside an app means search IN that app. */
    fun forContext(ctx: Context, c: Command): Command =
        if (c is Command.WebSearch && enabled && currentApp(ctx) != null) Command.SearchInApp(c.query) else c

    fun openAccessibilitySettings(ctx: Context) {
        runCatching {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // ---------------- Media (no Accessibility needed) ----------------

    fun media(ctx: Context, key: MediaKey) {
        val code = when (key) {
            MediaKey.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            MediaKey.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaKey.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaKey.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaKey.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        val am = ctx.getSystemService(AudioManager::class.java)
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    // ---------------- Screen actions ----------------

    /**
     * Performs [cmd] after [delayMs] (time for K's popup to get out of the way).
     * [done] gets a short message describing what happened.
     */
    fun perform(ctx: Context, cmd: Command, delayMs: Long, done: (String) -> Unit = {}) {
        main.postDelayed({
            val s = KAccessibilityService.instance
            if (s == null) {
                done("Turn on K in Accessibility settings")
                return@postDelayed
            }
            val msg = try {
                when (cmd) {
                    is Command.Global -> global(s, cmd.act)
                    is Command.Scroll -> scroll(s, cmd.dir)
                    is Command.Tap -> tap(s, cmd.target)
                    is Command.TypeText -> type(s, cmd.text)
                    is Command.SearchInApp -> { searchInApp(s, cmd.query, done); return@postDelayed }
                    else -> "Not a screen command"
                }
            } catch (e: Exception) {
                "Couldn't do that on this screen"
            }
            done(msg)
        }, delayMs)
    }

    private fun global(s: AccessibilityService, act: GlobalAct): String {
        val p = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        val (id, msg) = when (act) {
            GlobalAct.BACK -> AccessibilityService.GLOBAL_ACTION_BACK to "Back"
            GlobalAct.HOME -> AccessibilityService.GLOBAL_ACTION_HOME to "Home"
            GlobalAct.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS to "Recent apps"
            GlobalAct.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS to "Notifications"
            GlobalAct.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS to "Quick settings"
            GlobalAct.LOCK -> (if (p) AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN else -1) to "Locked"
            GlobalAct.SCREENSHOT -> (if (p) AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT else -1) to "Screenshot taken"
        }
        if (id < 0) return "Needs Android 9 or newer"
        return if (s.performGlobalAction(id)) msg else "Couldn't do that"
    }

    private fun scroll(s: AccessibilityService, dir: Dir): String {
        val dm = s.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        // Finger moves opposite to the content direction.
        val ok = when (dir) {
            Dir.DOWN -> swipe(s, w / 2, h * 0.72f, w / 2, h * 0.28f)
            Dir.UP -> swipe(s, w / 2, h * 0.28f, w / 2, h * 0.72f)
            Dir.RIGHT -> swipe(s, w * 0.85f, h / 2, w * 0.15f, h / 2)
            Dir.LEFT -> swipe(s, w * 0.15f, h / 2, w * 0.85f, h / 2)
        }
        return if (ok) "Scrolled ${dir.name.lowercase()}" else "Couldn't scroll"
    }

    private fun swipe(s: AccessibilityService, x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 280): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        return s.dispatchGesture(g, null, null)
    }

    private fun tapAt(s: AccessibilityService, x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        return s.dispatchGesture(g, null, null)
    }

    private fun nodes(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        root?.let { queue.add(it) }
        while (queue.isNotEmpty() && out.size < 2500) {
            val n = queue.removeFirst()
            out += n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return out
    }

    private fun label(n: AccessibilityNodeInfo): String =
        (n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString() ?: "")
            .lowercase().trim()

    private val ORDINALS = mapOf(
        "first" to 0, "1st" to 0, "second" to 1, "2nd" to 1, "third" to 2, "3rd" to 2,
        "fourth" to 3, "4th" to 3, "fifth" to 4, "5th" to 4, "last" to -1,
    )

    /** "first video", "second result", "third post": the nth big tappable item on screen. */
    private fun tapNth(s: AccessibilityService, root: AccessibilityNodeInfo, index: Int, target: String): String {
        val dm = s.resources.displayMetrics
        val minW = dm.widthPixels * 0.5f
        val top = dm.heightPixels * 0.12f
        val items = nodes(root)
            .filter { it.isClickable && it.isVisibleToUser }
            .map { n -> n to Rect().also { n.getBoundsInScreen(it) } }
            .filter { (_, r) -> r.width() >= minW && r.height() >= dm.heightPixels * 0.06f && r.top >= top }
            .sortedWith(compareBy({ it.second.top }, { it.second.left }))
            .distinctBy { it.second.top / 20 }
        if (items.isEmpty()) return "I couldn't find a $target"
        val pick = if (index < 0) items.last() else items.getOrNull(index) ?: return "I can only see ${items.size} items"
        return if (pick.first.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
            tapAt(s, pick.second.exactCenterX(), pick.second.exactCenterY())
        ) "Opened the $target" else "Couldn't tap it"
    }

    /** Taps the on-screen element whose text or description best matches [target]. */
    fun tap(s: AccessibilityService, target: String): String {
        val root = s.rootInActiveWindow ?: return "I can't see the screen"
        val t = TextUtil.norm(target)
        ORDINALS[t.split(" ").first()]?.let { idx -> return tapNth(s, root, idx, target) }
        val best = nodes(root)
            .filter { it.isVisibleToUser }
            .mapNotNull { n ->
                val l = TextUtil.norm(label(n))
                if (l.isEmpty()) return@mapNotNull null
                val score = when {
                    l == t -> 0
                    l.startsWith(t) -> 1
                    l.split(" ").any { it == t } -> 2
                    l.contains(t) -> 3
                    else -> {
                        val d = TextUtil.levenshtein(l, t)
                        if (d <= max(1, t.length / 4)) 10 + d else TextUtil.NO_MATCH
                    }
                }
                if (score < TextUtil.NO_MATCH) n to score else null
            }
            .minByOrNull { it.second }?.first
            ?: return "I couldn't find “$target” on screen"

        var n: AccessibilityNodeInfo? = best
        while (n != null && !n.isClickable) n = n.parent
        if (n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return "Tapped $target"

        val r = Rect().also { best.getBoundsInScreen(it) }
        return if (tapAt(s, r.exactCenterX(), r.exactCenterY())) "Tapped $target" else "Couldn't tap $target"
    }

    private fun findEditable(s: AccessibilityService): AccessibilityNodeInfo? {
        val root = s.rootInActiveWindow ?: return null
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }?.let { return it }
        return nodes(root).firstOrNull { it.isEditable && it.isVisibleToUser }
    }

    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun submit(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
    }

    fun type(s: AccessibilityService, text: String): String {
        val field = findEditable(s) ?: return "There's no text box on screen"
        return if (setText(field, text)) "Typed it" else "Couldn't type there"
    }

    /** Opens the app's search (if needed), types [query] and presses enter. */
    private fun searchInApp(s: AccessibilityService, query: String, done: (String) -> Unit) {
        findEditable(s)?.let { field ->
            setText(field, query); submit(field)
            done("Searching $query")
            return
        }
        // No search box yet: tap the app's search icon first.
        val root = s.rootInActiveWindow
        val searchBtn = nodes(root).firstOrNull { n ->
            n.isVisibleToUser && (label(n).contains("search") || n.viewIdResourceName?.lowercase()?.contains("search") == true)
        }
        if (searchBtn == null) {
            done("I couldn't find a search button here")
            return
        }
        var c: AccessibilityNodeInfo? = searchBtn
        while (c != null && !c.isClickable) c = c.parent
        if (c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            val r = Rect().also { searchBtn.getBoundsInScreen(it) }
            tapAt(s, r.exactCenterX(), r.exactCenterY())
        }
        main.postDelayed({
            val field = findEditable(s)
            if (field != null && setText(field, query)) {
                submit(field)
                done("Searching $query")
            } else done("Opened search. Say “type …” to enter text")
        }, 900)
    }
}
