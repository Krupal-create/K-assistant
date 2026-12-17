package com.kariappa.k

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat

/**
 * Invisible helper: shows Android's unlock screen and, if you allowed it,
 * types your saved PIN. Then opens whatever you asked for (EXTRA_THEN).
 */
class UnlockActivity : ComponentActivity() {

    companion object {
        const val EXTRA_THEN = "then"
        const val EXTRA_USE_PIN = "use_pin"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }

        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) {
            unlocked()
            return
        }
        val usePin = intent.getBooleanExtra(EXTRA_USE_PIN, false)

        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = unlocked()
            override fun onDismissCancelled() = fail(if (usePin) "Unlocking was cancelled, Sir." else "")
            override fun onDismissError() = fail("Android didn't show the unlock screen, Sir.")
        })

        if (usePin) {
            val pin = SecureStore.decrypt(KPrefs(this).pinEncrypted)
            if (pin.isNullOrBlank()) {
                fail("I couldn't read your saved PIN, Sir. Please save it again in K's Security settings.")
                return
            }
            handler.postDelayed({
                ScreenControl.enterPin(pin) { ok, reason -> if (!ok) fail(reason) }
            }, 800)
            handler.postDelayed({ fail("The PIN didn't unlock the phone, Sir. Please check the PIN saved in K.") }, 12_000)
        } else {
            handler.postDelayed({ fail("") }, 60_000)
        }
    }

    private fun unlocked() {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        IntentCompat.getParcelableExtra(intent, EXTRA_THEN, Intent::class.java)?.let {
            runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        if (intent.getBooleanExtra(EXTRA_USE_PIN, false)) Speaker.shared(this).say("Unlocked, Sir.")
        finish()
    }

    private fun fail(reason: String) {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        if (reason.isNotBlank()) Speaker.shared(this).say(reason)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
