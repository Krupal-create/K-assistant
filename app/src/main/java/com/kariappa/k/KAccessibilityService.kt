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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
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
