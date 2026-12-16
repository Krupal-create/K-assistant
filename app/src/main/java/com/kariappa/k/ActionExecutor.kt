package com.kariappa.k

import android.Manifest
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns a [Command] into a real phone action — but only if you allowed that
 * capability in K's settings. Runs inside [AssistantActivity] (a foreground
 * activity), so Android lets it open apps and place calls.
 */
class ActionExecutor(
    private val activity: AssistantActivity,
    private val prefs: KPrefs,
) {

    fun execute(cmd: Command): Outcome {
        val cap = cmd.capability
        if (cap != null && !prefs.isAllowed(cap)) {
            return Outcome.Done("I'm not allowed to ${cap.verb}. You can turn that on in the K app.")
        }
        return guard {
            when (cmd) {
                is Command.Call -> call(cmd)
                is Command.Sms -> sms(cmd)
                is Command.WhatsApp -> whatsapp(cmd)
                is Command.OpenApp -> openApp(cmd.app)
                is Command.Flashlight -> flashlight(cmd.on)
                is Command.SetAlarm -> setAlarm(cmd.hour, cmd.minute)
                is Command.SetTimer -> setTimer(cmd.seconds)
                is Command.Volume -> volume(cmd.direction)
                is Command.Navigate -> navigate(cmd.place)
                is Command.WebSearch -> {
                    val c = ScreenControl.forContext(activity, cmd)
                    if (c is Command.SearchInApp) screen(c) else webSearch(cmd.query)
                }
                is Command.YouTube -> youtube(cmd.query)
                is Command.OpenCamera -> camera(cmd.selfie)
                Command.TellTime -> Outcome.Done("It's ${SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())}.")
                Command.TellDate -> Outcome.Done("Today is ${SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(Date())}.")
                Command.Battery -> battery()
                is Command.OpenPanel -> panel(cmd.panel)
                is Command.Global, is Command.Scroll, is Command.Tap, is Command.TypeText, is Command.SearchInApp -> screen(cmd)
                is Command.Media -> {
                    val key = cmd.key
                    Outcome.Done("", after = { ScreenControl.media(activity.applicationContext, key) })
                }
                is Command.Say -> Outcome.Done(cmd.text)
                is Command.NeedMoreInfo -> Outcome.Done(cmd.prompt)
                Command.Cancel -> Outcome.Done("Okay.")
                is Command.Unknown -> Outcome.Done("Sorry, I don't know how to do that yet.")
            }
        }
    }

    private inline fun guard(block: () -> Outcome): Outcome = try {
        block()
    } catch (e: SecurityException) {
        Log.w(TAG, "blocked", e)
        Outcome.Done("Android blocked that. Check K's permissions in the K app.")
    } catch (e: Exception) {
        Log.e(TAG, "action failed", e)
        Outcome.Done("Something went wrong doing that.")
    }

    private fun missing(vararg perms: String): Array<String> = perms.filter {
        ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED
    }.toTypedArray()

    private fun notFound(name: String) = Outcome.Done("I couldn't find $name in your contacts.")

    /** Starts another app. If the phone is locked, asks you to unlock first. */
    private fun launch(intent: Intent, unlock: Boolean = true): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val km = activity.getSystemService(KeyguardManager::class.java)
        return try {
            if (unlock && km?.isKeyguardLocked == true) {
                activity.awaitingUnlock = true
                km.requestDismissKeyguard(activity, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        runCatching { activity.startActivity(intent) }
                        activity.finish()
                    }
                    override fun onDismissCancelled() = activity.finish()
                    override fun onDismissError() = activity.finish()
                })
            } else {
                activity.startActivity(intent)
            }
            activity.launchedApp = true
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    // ---------- Calls & messages ----------

    private fun call(cmd: Command.Call): Outcome {
        val isNumber = cmd.contact.none { it.isLetter() }
        val need = if (isNumber) missing(Manifest.permission.CALL_PHONE)
        else missing(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)
        if (need.isNotEmpty()) {
            return Outcome.NeedsPermission(need, "K needs phone and contacts access to call.") { call(cmd) }
        }
        val c = ContactsHelper.find(activity, cmd.contact) ?: return notFound(cmd.contact)
        val doCall: () -> Outcome = {
            Outcome.Done("Calling ${c.name}.", after = {
                runCatching { launch(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", c.number, null)), unlock = false) }
            })
        }
        return if (prefs.mustConfirm(Capability.CALLS)) Outcome.NeedsConfirm("Call ${c.name}?", doCall) else doCall()
    }

    private fun sms(cmd: Command.Sms): Outcome {
        val need = missing(Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)
        if (need.isNotEmpty()) {
            return Outcome.NeedsPermission(need, "K needs SMS and contacts access to send messages.") { sms(cmd) }
        }
        if (cmd.message.isBlank()) {
            return Outcome.Done("What should it say? Try: message ${cmd.contact} saying I'm on the way.")
        }
        val c = ContactsHelper.find(activity, cmd.contact) ?: return notFound(cmd.contact)
        val send: () -> Outcome = {
            guard {
                val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    activity.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION") SmsManager.getDefault()
                }
                sm.sendMultipartTextMessage(c.number, null, sm.divideMessage(cmd.message), null, null)
                Outcome.Done("Sent to ${c.name}.")
            }
        }
        return if (prefs.mustConfirm(Capability.SMS)) {
            Outcome.NeedsConfirm("Send “${cmd.message}” to ${c.name}?", send)
        } else send()
    }

    private fun whatsapp(cmd: Command.WhatsApp): Outcome {
        val need = missing(Manifest.permission.READ_CONTACTS)
        if (need.isNotEmpty()) {
            return Outcome.NeedsPermission(need, "K needs contacts access for WhatsApp.") { whatsapp(cmd) }
        }
        val c = ContactsHelper.find(activity, cmd.contact) ?: return notFound(cmd.contact)
        val text = if (cmd.message.isBlank()) "" else "?text=" + Uri.encode(cmd.message)
        val uri = Uri.parse("https://wa.me/${toInternational(c.number)}$text")
        val opened = launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")) ||
            launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp.w4b")) ||
            launch(Intent(Intent.ACTION_VIEW, uri))
        if (!opened) return Outcome.Done("WhatsApp isn't installed.")
        return Outcome.Done(
            if (cmd.message.isBlank()) "Opening ${c.name} on WhatsApp."
            else "Your message to ${c.name} is ready. Tap send."
        )
    }

    /** WhatsApp needs country code. 10-digit numbers are treated as Indian (+91). */
    private fun toInternational(raw: String): String {
        val plus = raw.trim().startsWith("+")
        val d = raw.filter { it.isDigit() }
        return when {
            plus -> d
            d.startsWith("00") -> d.drop(2)
            d.length == 11 && d.startsWith("0") -> "91" + d.drop(1)
            d.length == 10 -> "91$d"
            else -> d
        }
    }

    // ---------- Apps ----------

    private fun openApp(name: String): Outcome {
        val pm = activity.packageManager
        val target = TextUtil.norm(name).replace(" ", "")
        if (target.isEmpty()) return Outcome.Done("Which app should I open?")

        @Suppress("DEPRECATION")
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).filter { it.activityInfo.packageName != activity.packageName }

        val best = apps
            .map { it to TextUtil.matchScore(TextUtil.norm(it.loadLabel(pm).toString()).replace(" ", ""), target) }
            .minByOrNull { it.second }
        if (best == null || best.second >= TextUtil.NO_MATCH) {
            // Not an app: maybe it's a button or tab on screen ("open comments", "open settings tab").
            if (ScreenControl.enabled && ScreenControl.currentApp(activity) != null) return screen(Command.Tap(name))
            return Outcome.Done("I couldn't find an app called $name.")
        }
        val info = best.first.activityInfo
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(info.packageName, info.name)
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (!launch(intent)) return Outcome.Done("I couldn't open $name.")
        return Outcome.Done("Opening ${best.first.loadLabel(pm)}.")
    }

    // ---------- The app on screen ----------

    /** Closes K's popup, then performs the action inside the app underneath. */
    private fun screen(cmd: Command): Outcome {
        if (!ScreenControl.enabled) {
            val ctx = activity.applicationContext
            return Outcome.Done(
                "To control apps I need Accessibility access, sir. Turn on K in the list I'm opening.",
                after = { ScreenControl.openAccessibilitySettings(ctx) },
            )
        }
        val ctx = activity.applicationContext
        return Outcome.Done("", after = { ScreenControl.perform(ctx, cmd, 650) })
    }

    // ---------- Device ----------

    private fun flashlight(on: Boolean): Outcome {
        val cm = activity.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return Outcome.Done("This phone doesn't have a flashlight.")
        cm.setTorchMode(id, on)
        return Outcome.Done(if (on) "Torch on." else "Torch off.")
    }

    private fun setAlarm(h: Int, m: Int): Outcome {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h)
            .putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "K alarm")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!launch(intent, unlock = false)) return Outcome.Done("I couldn't find a clock app.")
        val hour12 = if (h % 12 == 0) 12 else h % 12
        return Outcome.Done(String.format(Locale.ENGLISH, "Alarm set for %d:%02d %s.", hour12, m, if (h < 12) "AM" else "PM"))
    }

    private fun setTimer(seconds: Int): Outcome {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "K timer")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!launch(intent, unlock = false)) return Outcome.Done("I couldn't find a clock app.")
        return Outcome.Done("Timer set for ${humanDuration(seconds)}.")
    }

    private fun humanDuration(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return listOfNotNull(
            if (h > 0) "$h hour${if (h > 1) "s" else ""}" else null,
            if (m > 0) "$m minute${if (m > 1) "s" else ""}" else null,
            if (sec > 0) "$sec second${if (sec > 1) "s" else ""}" else null,
        ).joinToString(" ")
    }

    private fun volume(d: VolumeDir): Outcome {
        val am = activity.getSystemService(AudioManager::class.java)
        val s = AudioManager.STREAM_MUSIC
        val ui = AudioManager.FLAG_SHOW_UI
        when (d) {
            VolumeDir.UP -> repeat(2) { am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, ui) }
            VolumeDir.DOWN -> repeat(2) { am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, ui) }
            VolumeDir.MUTE -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, ui)
            VolumeDir.UNMUTE -> am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, ui)
            VolumeDir.MAX -> am.setStreamVolume(s, am.getStreamMaxVolume(s), ui)
        }
        return Outcome.Done(
            when (d) {
                VolumeDir.UP -> "Volume up."
                VolumeDir.DOWN -> "Volume down."
                VolumeDir.MUTE -> ""
                VolumeDir.UNMUTE -> "Sound is back."
                VolumeDir.MAX -> "Volume at maximum."
            }
        )
    }

    private fun battery(): Outcome {
        val bm = activity.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return Outcome.Done("Battery is at $pct percent${if (bm.isCharging) " and charging." else "."}")
    }

    private fun panel(p: Panel): Outcome {
        val q = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val intent = when (p) {
            Panel.WIFI -> Intent(if (q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS)
            Panel.INTERNET -> Intent(if (q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS)
            Panel.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            Panel.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
        }
        if (!launch(intent)) return Outcome.Done("I couldn't open that setting.")
        // Android doesn't let normal apps flip Wi-Fi/Bluetooth directly, so K opens the switch for you.
        return Outcome.Done(
            when (p) {
                Panel.WIFI -> "Here's your Wi-Fi switch."
                Panel.BLUETOOTH -> "Here's Bluetooth."
                Panel.INTERNET -> "Here are your internet controls."
                Panel.SETTINGS -> "Opening settings."
            }
        )
    }

    // ---------- Web, maps, media ----------

    private fun navigate(place: String): Outcome {
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place)))
            .setPackage("com.google.android.apps.maps")
        if (!launch(nav) && !launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))))) {
            return Outcome.Done("I couldn't find a maps app.")
        }
        return Outcome.Done("Starting directions to $place.")
    }

    private fun webSearch(q: String): Outcome {
        val ok = launch(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)) ||
            launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
        return Outcome.Done(if (ok) "Searching for $q." else "I couldn't open a browser.")
    }

    private fun youtube(q: String): Outcome {
        val ok = launch(Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", q)) ||
            launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))))
        return Outcome.Done(if (ok) "Here's $q on YouTube." else "I couldn't open YouTube.")
    }

    private fun camera(selfie: Boolean): Outcome {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        if (selfie) {
            // Not standard, but most camera apps (Google, Samsung, Xiaomi) honour one of these.
            intent.putExtra("android.intent.extras.CAMERA_FACING", 1)
                .putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
                .putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
        }
        if (!launch(intent)) return Outcome.Done("I couldn't open the camera.")
        return Outcome.Done(if (selfie) "Smile!" else "Opening the camera.")
    }

    companion object {
        private const val TAG = "K"
    }
}
