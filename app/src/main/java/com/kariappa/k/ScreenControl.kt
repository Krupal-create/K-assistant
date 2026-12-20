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
        c is Command.Global || c is Command.Scroll || c is Command.Tap || c is Command.TypeText ||
            c is Command.SearchInApp || c is Command.LongPress || c == Command.Submit

    private val DESTRUCTIVE = Regex(
        """\b(?:delete|remove|trash|bin|discard|erase|clear|wipe|uninstall|sign out|log ?out|block|report|unfriend|unfollow|pay|transfer|archive)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Things that can't easily be undone (delete, remove, clear, uninstall, sign out, pay…): K asks first. */
    fun isDestructive(c: Command): Boolean = when (c) {
        is Command.Tap -> DESTRUCTIVE.containsMatchIn(c.target)
        is Command.LongPress -> false
        else -> false
    }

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
                    is Command.LongPress -> longPress(s, cmd.target)
                    Command.Submit -> submitFocused(s)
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
        val word = dir.name.lowercase()
        val root = s.rootInActiveWindow

        // 1) Ask the app to scroll its main list (YouTube feed, Gmail inbox, chats…). Most reliable.
        val vertical = dir == Dir.UP || dir == Dir.DOWN
        val forward = dir == Dir.DOWN || dir == Dir.RIGHT
        val candidates = nodes(root)
            .filter { it.isScrollable && it.isVisibleToUser }
            .map { n -> n to Rect().also { n.getBoundsInScreen(it) } }
            .filter { (_, r) -> if (vertical) r.height() > r.width() * 0.6f else r.width() > r.height() }
            .sortedByDescending { (_, r) -> r.width().toLong() * r.height() }
        for ((node, _) in candidates.take(3)) {
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (node.performAction(action)) return "Scrolled $word"
        }

        // 2) Swipe like a finger, only in the part of the screen ABOVE K's panel.
        val dm = s.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val topLimit = h * 0.14f
        val panelTop = KPanel.topOnScreen.toFloat()
        val bottomLimit = (if (panelTop > h * 0.3f) panelTop else h * 0.88f) - 24 * dm.density
        val span = (bottomLimit - topLimit).coerceAtLeast(h * 0.2f)
        val ok = when (dir) {
            // Finger moves opposite to the content: to see what's below, the finger swipes up.
            Dir.DOWN -> swipe(s, w / 2, bottomLimit, w / 2, bottomLimit - span * 0.85f, 350)
            Dir.UP -> swipe(s, w / 2, topLimit, w / 2, topLimit + span * 0.85f, 350)
            Dir.RIGHT -> swipe(s, w * 0.88f, (topLimit + bottomLimit) / 2, w * 0.12f, (topLimit + bottomLimit) / 2, 300)
            Dir.LEFT -> swipe(s, w * 0.12f, (topLimit + bottomLimit) / 2, w * 0.88f, (topLimit + bottomLimit) / 2, 300)
        }
        return if (ok) "Scrolled $word" else "I couldn't scroll here, Sir"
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

    /** Press and hold an element (selects items in Gmail, WhatsApp, Photos… before delete/forward). */
    fun longPress(s: AccessibilityService, target: String): String {
        val root = s.rootInActiveWindow ?: return "I can't see the screen"
        val t = TextUtil.norm(target)
        val node = nodes(root).filter { it.isVisibleToUser }.firstOrNull { n ->
            val l = TextUtil.norm(label(n)); l.isNotEmpty() && (l == t || l.contains(t))
        } ?: return "I couldn't find “$target” on screen"
        var c: AccessibilityNodeInfo? = node
        while (c != null && !c.isLongClickable) c = c.parent
        if (c?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true) return "Selected $target"
        val r = Rect().also { node.getBoundsInScreen(it) }
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 900)).build()
        return if (s.dispatchGesture(g, null, null)) "Selected $target" else "Couldn't press $target"
    }

    /** Press the keyboard's enter / search / send key in the focused text box. */
    fun submitFocused(s: AccessibilityService): String {
        val field = findEditable(s) ?: return "There's no text box to submit, Sir"
        submit(field)
        return "Done"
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

    /** Opens the app's search (if needed), waits for the search box, types [query] and submits. */
    private fun searchInApp(s: AccessibilityService, query: String, done: (String) -> Unit) {
        fun typeAndSubmit(field: AccessibilityNodeInfo): Boolean {
            if (!setText(field, query)) return false
            main.postDelayed({ submit(field) }, 250)
            return true
        }
        findEditable(s)?.let { field ->
            if (typeAndSubmit(field)) { done("Searching $query"); return }
        }
        // No search box yet: tap the app's search icon first.
        val searchBtn = nodes(s.rootInActiveWindow).firstOrNull { n ->
            n.isVisibleToUser && (label(n).contains("search") || n.viewIdResourceName?.lowercase()?.contains("search") == true)
        }
        if (searchBtn == null) {
            done("I couldn't find a search button in this app, Sir")
            return
        }
        clickNode(s, searchBtn)
        // Wait for the search box to appear (apps animate it in), then type.
        var tries = 0
        fun poll() {
            val field = findEditable(s)
            if (field != null && typeAndSubmit(field)) {
                done("Searching $query")
            } else if (++tries < 12) {
                main.postDelayed({ poll() }, 300)
            } else {
                done("The search box didn't appear, Sir")
            }
        }
        main.postDelayed({ poll() }, 400)
    }

    private fun clickNode(s: AccessibilityService, node: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = node
        while (c != null && !c.isClickable) c = c.parent
        if (c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        val r = Rect().also { node.getBoundsInScreen(it) }
        return tapAt(s, r.exactCenterX(), r.exactCenterY())
    }

    // ---------------- Reading the screen for the AI ----------------

    /** Short description of what's visible in the current app, for the AI. Null if not available. */
    fun screenSummary(ctx: Context): String? {
        val s = KAccessibilityService.instance ?: return null
        val app = currentApp(ctx) ?: return null
        val root = s.rootInActiveWindow ?: return null
        if (root.packageName?.toString() == ctx.packageName) return null
        val appName = runCatching {
            ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(app, 0)).toString()
        }.getOrDefault(app)
        // Everything readable on screen, top to bottom: buttons, boxes AND the actual content
        // (messages, email bodies, articles), so K can read, explain and act on it.
        val visible = nodes(root).filter { it.isVisibleToUser }
        val rect = android.graphics.Rect()
        val items = visible
            .mapNotNull { n ->
                val hint = if (n.isEditable) n.hintText?.toString().orEmpty() else ""
                val raw = (n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString() ?: hint)
                    .replace(Regex("\\s+"), " ").trim()
                if (raw.isBlank()) return@mapNotNull null
                val kind = when {
                    n.isEditable -> if (hint.isNotBlank() && hint != raw) "text box: $hint" else "text box"
                    n.isLongClickable && !n.isClickable -> "item"
                    n.isClickable || n.parent?.isClickable == true -> "button"
                    else -> "text"
                }
                // Short labels stay whole; long content is kept (trimmed) for reading.
                val shown = if (raw.length > 600) raw.take(600) + "…" else raw
                n.getBoundsInScreen(rect)
                Triple(rect.top, rect.left, "- $shown ($kind)")
            }
            .sortedWith(compareBy({ it.first / 24 }, { it.second }))   // reading order
            .map { it.third }
            .distinct()
        val out = StringBuilder()
        for (line in items) {
            if (out.length + line.length > 7000) { out.append("- … more below (scroll to see)\n"); break }
            out.append(line).append('\n')
        }
        return "$appName\n" + out.toString().trimEnd()
    }

    // ---------------- Unlock with PIN ----------------

    /**
     * Types [pin] on the lock-screen keypad (which must already be showing) and presses enter.
     * [done] gets (success, reason).
     */
    fun enterPin(pin: String, done: (Boolean, String) -> Unit) {
        val s = KAccessibilityService.instance
        if (s == null) {
            done(false, "Accessibility for K is off, Sir, so I can't type your PIN.")
            return
        }
        var attempts = 0
        fun allNodes(): List<AccessibilityNodeInfo> {
            val roots = runCatching { s.windows.mapNotNull { it.root } }.getOrDefault(emptyList()) +
                listOfNotNull(s.rootInActiveWindow)
            return roots.flatMap { nodes(it) }.filter { it.isVisibleToUser }
        }
        fun keyLabel(n: AccessibilityNodeInfo) =
            (n.contentDescription?.toString()?.takeIf { it.isNotBlank() } ?: n.text?.toString() ?: "").trim()
        fun keyFor(all: List<AccessibilityNodeInfo>, d: Char) = all.firstOrNull { n ->
            val l = keyLabel(n)
            l == d.toString() || (l.length <= 8 && l.firstOrNull() == d && l.drop(1).none { it.isDigit() })
        }
        fun attempt() {
            val all = allNodes()
            val keys = pin.map { keyFor(all, it) }
            if (keys.any { it == null }) {
                attempts++
                if (attempts == 3) {
                    // Keypad not visible yet: swipe up on the lock screen to reveal it.
                    val dm = s.resources.displayMetrics
                    swipe(s, dm.widthPixels / 2f, dm.heightPixels * 0.85f, dm.widthPixels / 2f, dm.heightPixels * 0.3f)
                }
                if (attempts < 10) main.postDelayed({ attempt() }, 400)
                else done(false, "I couldn't find the PIN keypad on your lock screen, Sir. Your phone may not allow apps to type the PIN.")
                return
            }
            keys.forEachIndexed { i, k ->
                main.postDelayed({ k?.let { clickNode(s, it) } }, i * 140L)
            }
            main.postDelayed({
                val enter = allNodes().firstOrNull { n ->
                    keyLabel(n).lowercase() in setOf("enter", "ok", "done", "unlock", "confirm", "go")
                }
                enter?.let { clickNode(s, it) }
                done(true, "")
            }, pin.length * 140L + 300)
        }
        attempt()
    }
}
