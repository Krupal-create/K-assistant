package com.kariappa.k

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Invisible helper that asks Android for a permission K needs mid-conversation, then continues. */
class PermissionActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PERMS = "perms"
    }

    private val launcher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        KBus.session?.onPermissionResult(result.values.all { it })
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        val perms = intent.getStringArrayExtra(EXTRA_PERMS)
        if (perms.isNullOrEmpty()) {
            finish()
            return
        }
        launcher.launch(perms)
    }
}
