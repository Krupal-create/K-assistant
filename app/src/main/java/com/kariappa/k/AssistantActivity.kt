package com.kariappa.k

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat

/**
 * Entry point for "Talk to K" (app button, Quick Settings tile, assist gesture, notification).
 * • Phone unlocked: starts K and hands over to the floating panel (this screen closes).
 * • Phone locked: shows K here, over the lock screen.
 */
class AssistantActivity : ComponentActivity() {

    companion object {
        const val EXTRA_FROM_WAKE = "from_wake"
        const val EXTRA_TEXT = "text"

        @Volatile
        var isAlive = false
            private set

        @Volatile
        var current: AssistantActivity? = null
            private set
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) proceed()
        else {
            Speaker.shared(this).say("I need microphone access, Sir. Please allow it in K's settings.")
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isAlive = true
        current = this
        showOverLockScreen()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(NotificationManager::class.java)?.cancel(WakeWordService.ALERT_ID)

        setContent {
            KTheme {
                ListeningScreen(onClose = {
                    KBus.session?.end()
                    finish()
                })
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            proceed()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        getSystemService(NotificationManager::class.java)?.cancel(WakeWordService.ALERT_ID)
        if (KBus.session == null) proceed()
    }

    private fun proceed() {
        if (KBus.session != null) {
            maybeHandOver()
            return
        }
        WakeWordService.talk(this, intent?.getStringExtra(EXTRA_TEXT))
        maybeHandOver()
    }

    /** If K's floating panel is already showing, it takes over and this screen closes. */
    private fun maybeHandOver() {
        if (WakeWordService.panelVisible) finish()
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    override fun onDestroy() {
        isAlive = false
        if (current === this) current = null
        // If this view was K's only screen, the conversation can't continue: go back to "Hey K".
        if (!isChangingConfigurations && !WakeWordService.panelVisible) KBus.session?.end()
        super.onDestroy()
    }
}
