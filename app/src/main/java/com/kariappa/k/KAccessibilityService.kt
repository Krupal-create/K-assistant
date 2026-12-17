package com.kariappa.k

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Lets K see and control the app on screen (scroll, tap, type, go back…).
 * You switch it on once: phone Settings → Accessibility → K.
 */
class KAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: KAccessibilityService? = null
            private set

        /** The last real app you were in (not K, not the notification shade). */
        @Volatile
        var lastPackage: String? = null
            private set
    }

    private var lastCheck = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        keepListenerAlive()
    }

    /** Android keeps Accessibility services running, so K uses this one to restart its listener if it was killed. */
    private fun keepListenerAlive() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastCheck < 20_000) return
        lastCheck = now
        if (KPrefs(this).wakeEnabled && !WakeWordService.isRunning && VoskModels.isReady(this)) {
            // Starting from here is often blocked (or given a muted mic) by Android; the detector reports
            // a muted mic itself, and a refused start shows the "tap to restart" notice.
            if (runCatching { WakeWordService.start(this) }.isFailure) WakeWordService.notifyRestart(this)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        keepListenerAlive()
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return
        lastPackage = pkg
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
