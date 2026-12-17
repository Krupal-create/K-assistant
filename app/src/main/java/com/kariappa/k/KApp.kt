package com.kariappa.k

import android.app.Application
import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves the reason if K ever crashes, so the K app can show it (and you can send it to me). */
class KApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val time = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date())
                getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY, "$time · ${thread.name}\n${Log.getStackTraceString(error)}".take(5000))
                    .commit()
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        private const val PREFS = "k_crash"
        private const val KEY = "last"

        fun lastCrash(ctx: Context): String? =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)

        fun clearCrash(ctx: Context) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        }
    }
}
